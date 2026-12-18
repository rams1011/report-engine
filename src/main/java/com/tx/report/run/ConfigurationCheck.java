package com.tx.report.run;

import com.tx.report.EngineSettings;
import com.tx.report.data.ApiDatasetReader;
import com.tx.report.data.DataSourceProvider;
import com.tx.report.definition.DefinitionValidator;
import com.tx.report.definition.ReportDefinition;
import com.tx.report.definition.ReportDefinition.Parameter;
import com.tx.report.definition.ReportDefinitionStore;
import com.tx.report.output.Destinations;
import com.tx.report.output.ReportWriter;
import com.tx.report.parameter.ParameterResolver;
import com.tx.report.parameter.ParameterSource;
import com.tx.report.parameter.ParameterValue;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.OutputStream;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Checks report definitions against this environment without producing reports: the definitions and their files,
 * the environment's values, databases, APIs and folders, and that templates can be filled. Queries are not run and
 * APIs are not called.
 */
@Slf4j
@Component
public class ConfigurationCheck {

    private final ReportDefinitionStore definitions;
    private final DefinitionValidator validator;
    private final ParameterResolver parameters;
    private final DataSourceProvider dataSources;
    private final ApiDatasetReader apis;
    private final List<ReportWriter> writers;
    private final Destinations destinations;
    private final String environment;

    /**
     * A database connection attempt; a database is tried again only by a report with other timeouts.
     *
     * @param name              the database's logical name
     * @param connectionTimeout the report's connection timeout
     * @param checkTimeout      the report's check timeout
     */
    private record Attempt(String name, Duration connectionTimeout, Duration checkTimeout) {
    }

    /** Creates the check with the services it uses. */
    ConfigurationCheck(ReportDefinitionStore definitions, DefinitionValidator validator, ParameterResolver parameters,
                       DataSourceProvider dataSources, ApiDatasetReader apis, List<ReportWriter> writers,
                       Destinations destinations, EngineSettings settings) {
        this.definitions = definitions;
        this.validator = validator;
        this.parameters = parameters;
        this.dataSources = dataSources;
        this.apis = apis;
        this.writers = writers;
        this.destinations = destinations;
        this.environment = settings.env();
    }

    /**
     * Checks one report, or every report when the command line names none.
     *
     * @param commandLine the arguments from Control-M
     * @throws ReportException with exit code 3 if anything is wrong; the problems have been logged
     */
    public void run(CommandLine commandLine) {
        commandLine.requireValid();
        List<String> reportIds = commandLine.reportId() == null ? definitions.reportIds() : List.of(commandLine.reportId());
        if (reportIds.isEmpty()) {
            throw ReportException.invalid("There are no report definitions to check");
        }
        log.info("Checking the configuration of environment {}", environment);
        // Each database and folder is tried once, however many reports use it: an unreachable one takes a while.
        Map<Attempt, Optional<String>> connections = new HashMap<>();
        Map<String, Optional<String>> folders = new HashMap<>();
        int failed = 0;
        for (String reportId : reportIds) {
            failed += RunLog.forReport(reportId, () -> check(reportId, connections, folders)) ? 0 : 1;
        }
        if (failed > 0) {
            throw ReportException.invalid("Reports checked: " + reportIds.size() + ", with problems: " + failed);
        }
        log.info("Reports checked: {}, no problems", reportIds.size());
    }

    /** Checks one report, logs its problems and tells whether it passed. */
    private boolean check(String reportId, Map<Attempt, Optional<String>> connections, Map<String, Optional<String>> folders) {
        List<String> problems = new ArrayList<>();
        try {
            ReportDefinition report = definitions.load(reportId);
            validator.validate(reportId, report);
            checkServerValues(report, problems);
            checkConnections(report, connections, problems);
            checkApis(report, problems);
            checkFolder(report.destination(), folders).ifPresent(problems::add);
            checkTemplate(report, problems);
        } catch (ReportException invalid) {
            problems.add(invalid.getMessage());
        } catch (RuntimeException unexpected) {
            // One broken report must not hide the state of the others.
            log.debug("Check of {} failed", reportId, unexpected);
            problems.add("the check failed unexpectedly: " + unexpected);
        }
        if (problems.isEmpty()) {
            log.info("{}: OK", reportId);
            return true;
        }
        log.error("{}: {}", reportId, problems.size() == 1 ? problems.get(0)
                : ReportException.invalid(problems.size() + " problems", problems).getMessage());
        return false;
    }

    /** Checks that this server's settings have a valid value for each {@code environment} parameter. */
    private void checkServerValues(ReportDefinition report, List<String> problems) {
        for (Parameter parameter : report.parameters()) {
            if (parameter.source() == ParameterSource.ENVIRONMENT) {
                try {
                    parameters.environment(parameter);
                } catch (IllegalArgumentException invalid) {
                    problems.add(parameter.name() + ": " + invalid.getMessage());
                }
            }
        }
    }

    /** Checks that each database the report uses answers, trying each with the same timeouts only once. */
    private void checkConnections(ReportDefinition report, Map<Attempt, Optional<String>> connections, List<String> problems) {
        for (String name : report.datasources()) {
            Attempt attempt = new Attempt(name, report.database().connectionTimeout(), report.database().checkTimeout());
            connections.computeIfAbsent(attempt, key -> connect(name, report)).ifPresent(problems::add);
        }
    }

    /** Checks that each API the report uses is in the settings; APIs are not called, as a call may be slow or cost money. */
    private void checkApis(ReportDefinition report, List<String> problems) {
        for (String name : report.apis()) {
            try {
                apis.api(name);
            } catch (ReportException unknown) {
                problems.add(unknown.getMessage());
            }
        }
    }

    /** Checks that files can be created in a destination, trying each folder only once; returns the problem, if any. */
    private Optional<String> checkFolder(ReportDefinition.Destination destination, Map<String, Optional<String>> folders) {
        try {
            return folders.computeIfAbsent(destinations.describe(destination), key -> {
                try {
                    destinations.checkWritable(destination);
                    return Optional.empty();
                } catch (ReportException unusable) {
                    return Optional.of(unusable.getMessage());
                }
            });
        } catch (ReportException notAllowed) {
            return Optional.of(notAllowed.getMessage());
        }
    }

    /** Connects to a database; returns the problem, if any. */
    private Optional<String> connect(String name, ReportDefinition report) {
        try (Connection connection = dataSources.get(name, report).getConnection()) {
            return connection.isValid(report.database().checkTimeoutSeconds()) ? Optional.empty()
                    : Optional.of("data source " + name + " does not answer");
        } catch (ReportException unknown) {
            return Optional.of(unknown.getMessage());
        } catch (SQLException failure) {
            Throwable cause = failure.getCause() instanceof SQLException database ? database : failure;
            return Optional.of("no connection to data source " + name + ": " + cause.getMessage());
        }
    }

    /**
     * Fills the template with sample parameters and no rows, to find wrong blocks and unknown names outside repeated
     * rows. Names inside repeated rows are only looked up when there is data.
     */
    private void checkTemplate(ReportDefinition report, List<String> problems) {
        Map<String, Object> samples = ParameterValue.samples(report);
        Map<String, List<Map<String, Object>>> noRows = new LinkedHashMap<>();
        report.datasets().forEach(dataset -> noRows.put(dataset.name(), List.of()));
        try {
            ReportWriter.of(writers, report.output().type()).write(report, samples, noRows, OutputStream.nullOutputStream());
        } catch (ReportException | IOException failure) {
            problems.add(failure.getMessage());
        }
    }
}
