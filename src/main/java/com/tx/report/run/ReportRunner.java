package com.tx.report.run;

import com.tx.report.EngineSettings;
import com.tx.report.ReportEngineApplication;
import com.tx.report.data.ApiDatasetReader;
import com.tx.report.data.DataSourceProvider;
import com.tx.report.data.DatasetReader;
import com.tx.report.data.ReportConnections;
import com.tx.report.definition.DefinitionValidator;
import com.tx.report.definition.ReportDefinition;
import com.tx.report.definition.ReportDefinition.Shape;
import com.tx.report.definition.ReportDefinitionStore;
import com.tx.report.output.Destinations;
import com.tx.report.output.FileNamePattern;
import com.tx.report.output.ReportWriter;
import com.tx.report.parameter.ParameterLog;
import com.tx.report.parameter.ParameterResolver;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Runs one report: checks its definition and parameters, reads each dataset and writes the file. */
@Slf4j
@Component
public class ReportRunner {
    /** Windows' name for this computer, shown in the log. */
    private static final String COMPUTER_NAME_VARIABLE = "COMPUTERNAME";
    /** Shown in the log when the computer's name is not known. */
    private static final String UNKNOWN_COMPUTER = "this computer";
    private static final long BYTES_PER_KB = 1024;

    private final String environment;
    private final ReportDefinitionStore definitions;
    private final DefinitionValidator validator;
    private final ParameterResolver parameters;
    private final DataSourceProvider dataSources;
    private final ReportConnections connections;
    private final DatasetReader datasets;
    private final ApiDatasetReader apiDatasets;
    private final List<ReportWriter> writers;
    private final Destinations destinations;

    /** Creates the runner with the services a run uses. */
    ReportRunner(ReportDefinitionStore definitions, DefinitionValidator validator, ParameterResolver parameters,
                 DataSourceProvider dataSources, ReportConnections connections, DatasetReader datasets,
                 ApiDatasetReader apiDatasets, List<ReportWriter> writers, Destinations destinations,
                 EngineSettings settings) {
        this.definitions = definitions;
        this.validator = validator;
        this.parameters = parameters;
        this.dataSources = dataSources;
        this.connections = connections;
        this.datasets = datasets;
        this.apiDatasets = apiDatasets;
        this.writers = writers;
        this.destinations = destinations;
        this.environment = settings.env();
    }

    /**
     * A report ready to read its data.
     *
     * @param report   the checked definition
     * @param values   the parameter values by name
     * @param folder   the folder the file goes to
     * @param fileName the file's name
     */
    private record Prepared(ReportDefinition report, Map<String, Object> values, Path folder, String fileName) {
    }

    /**
     * Runs a report.
     *
     * @param commandLine the arguments from Control-M
     * @param traceId     the run's trace ID, for the log
     * @throws ReportException if the report was not produced, unless it may be skipped without data
     */
    public void run(CommandLine commandLine, String traceId) {
        long started = System.nanoTime();
        log.info("Report {} started in environment {} (trace ID {})", commandLine.reportId(), environment, traceId);
        log.info("Running as {} on {} with Java {}. Settings and logs are in {}", System.getProperty("user.name"),
                System.getenv().getOrDefault(COMPUTER_NAME_VARIABLE, UNKNOWN_COMPUTER), Runtime.version(),
                System.getProperty(ReportEngineApplication.HOME_PROPERTY));
        Prepared run = RunLog.step("prepare", () -> prepare(commandLine));

        Map<String, List<Map<String, Object>>> data = query(run);
        connections.release();
        if (isEmpty(run.report(), data)) {
            switch (run.report().output().whenEmpty()) {
                case PRODUCE -> log.info("There is no data; the file is written without it");
                case SKIP -> {
                    log.info("Report {} finished in {} s: there is no data, so no file was written",
                            commandLine.reportId(), RunLog.seconds(started));
                    return;
                }
                case FAIL -> throw new ReportException(ExitCode.REPORT_FAILURE,
                        "There is no data, and output.whenEmpty is FAIL", null);
            }
        }
        requireSingleRows(run.report(), data);
        Path file = RunLog.step("write", () -> write(run, data));
        log.info("Report {} finished in {} s: {}", commandLine.reportId(), RunLog.seconds(started), file);
    }

    /** Loads and checks the definition, resolves the parameters and works out the file's folder and name. */
    private Prepared prepare(CommandLine commandLine) {
        commandLine.requireValid();
        ReportDefinition report = definitions.load(commandLine.reportId());
        validator.validate(commandLine.reportId(), report);
        log.info("Inputs: {}", ParameterLog.inputs(report, commandLine.inputs()));
        // Every name is looked up before the first query runs, which may be a lookup.
        destinations.require(report.destination());
        report.datasources().forEach(name -> dataSources.get(name, report));
        report.apis().forEach(apiDatasets::api);
        Map<String, Object> values = parameters.resolve(report, commandLine.inputs(),
                LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS));
        log.info("Parameters:{}", values.isEmpty() ? " none" : ParameterLog.all(report, values));
        try {
            return new Prepared(report, values, destinations.folder(report.destination(), values),
                    new FileNamePattern(report.output().fileName()).fill(destinations.nameValues(values)));
        } catch (IllegalArgumentException invalid) {
            throw ReportException.invalid(invalid.getMessage());
        }
    }

    /** Reads all datasets in order, stopping as soon as they have too many rows together. */
    private Map<String, List<Map<String, Object>>> query(Prepared run) {
        Map<String, List<Map<String, Object>>> data = new LinkedHashMap<>();
        int rowsLeft = run.report().output().maxRows();
        for (ReportDefinition.Dataset dataset : run.report().datasets()) {
            int limit = rowsLeft;
            List<Map<String, Object>> rows = RunLog.step("query " + dataset.name(), () -> query(run, dataset, limit));
            data.put(dataset.name(), rows);
            rowsLeft -= dataset.shape() == Shape.ROWS ? rows.size() : 0;
        }
        return data;
    }

    /** Tells whether the report has no data; single-row datasets count only when it has nothing else, as a total is a row even without data. */
    private static boolean isEmpty(ReportDefinition report, Map<String, List<Map<String, Object>>> data) {
        boolean onlySingleRows = report.datasets().stream().allMatch(dataset -> dataset.shape() == Shape.ROW);
        return report.datasets().stream().filter(dataset -> onlySingleRows || dataset.shape() == Shape.ROWS)
                .allMatch(dataset -> data.get(dataset.name()).isEmpty());
    }

    /** Fails the run when a dataset with shape {@code row} gave no row. */
    private static void requireSingleRows(ReportDefinition report, Map<String, List<Map<String, Object>>> data) {
        for (ReportDefinition.Dataset dataset : report.datasets()) {
            if (dataset.shape() == Shape.ROW && data.get(dataset.name()).isEmpty()) {
                throw new ReportException(ExitCode.REPORT_FAILURE,
                        "Dataset " + dataset.name() + " must give one row (shape: row), but gave none", null);
            }
        }
    }

    /** Reads one dataset from its query or its API, with no more rows than are left. */
    private List<Map<String, Object>> query(Prepared run, ReportDefinition.Dataset dataset, int rowsLeft) {
        boolean single = dataset.shape() == Shape.ROW;
        String tooMany = single ? "Dataset " + dataset.name() + " must give one row (shape: row), but gave several"
                : "The report has more than " + run.report().output().maxRows() + " rows (output.maxRows), reached in dataset "
                + dataset.name();
        if (dataset.fromApi()) {
            return apiDatasets.read(run.report(), dataset, run.values(), single ? 1 : rowsLeft, tooMany);
        }
        return datasets.read(new DatasetReader.Query(run.report(), "dataset " + dataset.name(), run.report().datasourceOf(dataset),
                dataset.query(), run.values()), single ? 1 : rowsLeft, tooMany);
    }

    /** Writes the report file and logs its size. */
    private Path write(Prepared run, Map<String, List<Map<String, Object>>> data) {
        long started = System.nanoTime();
        ReportWriter writer = ReportWriter.of(writers, run.report().output().type());
        String template = run.report().output().template();
        ReportDefinition.Destination destination = run.report().destination();
        log.info("Writing {} {} to {}", run.fileName(), template != null ? "from template " + template
                        : "with the columns of dataset " + run.report().datasets().get(0).name() + ", without a template",
                destination.folder() != null ? "folder " + run.folder()
                        : "destination " + destination.target() + " (" + run.folder() + ")");
        Path file = destinations.write(run.folder(), run.fileName(), out -> writer.write(run.report(), run.values(), data, out));
        log.info("File written in {} s, {} KB", RunLog.seconds(started), (file.toFile().length() + BYTES_PER_KB - 1) / BYTES_PER_KB);
        return file;
    }
}
