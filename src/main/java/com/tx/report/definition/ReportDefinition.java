package com.tx.report.definition;

import com.tx.report.DatabaseSettings;
import com.tx.report.parameter.ParameterSource;
import com.tx.report.parameter.ParameterType;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Everything the engine knows about a report, whatever store it came from.
 *
 * @param datasource logical name of the database, resolved by each server's settings ({@code database.datasource})
 * @param database   how the report uses its databases: the environment's {@code report.database} settings, with
 *                   those that the report's own {@code database:} block sets in their place
 * @param parameters in the order they are resolved
 * @param datasets   in the order they are run
 * @param destination where the file goes
 */
public record ReportDefinition(String reportId, String owner, String datasource, DatabaseSettings database,
                               List<Parameter> parameters, List<Dataset> datasets, Output output,
                               Destination destination) {

    /** Supplied for every report, without being declared: {@code {{REPORT_ID}}}, {@code :REPORT_ID}, {@code {REPORT_ID}}. */
    public static final String REPORT_ID = "REPORT_ID";

    /** The declared parameters, after the ones every report has. */
    public List<Parameter> allParameters() {
        List<Parameter> all = new ArrayList<>();
        all.add(new Parameter(REPORT_ID, ParameterType.STRING, ParameterSource.FIXED, false, false, null, null, List.of(),
                null, false, null, reportId, false, null, null, null));
        all.addAll(parameters);
        return all;
    }

    /** The parameter with this name, REPORT_ID included. */
    public Optional<Parameter> parameter(String name) {
        return allParameters().stream().filter(parameter -> parameter.name().equals(name)).findFirst();
    }

    /** The database a dataset reads: its own, or else the report's. */
    public String datasourceOf(Dataset dataset) {
        return ownOrReports(dataset.datasource());
    }

    /** Every data source that the report's queries use. */
    public Set<String> datasources() {
        Set<String> names = new LinkedHashSet<>();
        parameters.stream().filter(p -> p.source() == ParameterSource.LOOKUP).map(this::datasourceOf).forEach(names::add);
        datasets.stream().map(this::datasourceOf).forEach(names::add);
        return names;
    }

    /** The database a {@code lookup} parameter reads: its own, or else the report's. */
    public String datasourceOf(Parameter parameter) {
        return ownOrReports(parameter.datasource());
    }

    private String ownOrReports(String own) {
        return own == null ? datasource : own;
    }

    /**
     * @param multiple     whether the value is a list, written as {@code MA,NH,VT}
     * @param sensitive    whether its value must not appear in logs, messages and file names
     * @param min          for numbers, as {@code max}
     * @param allowed      the only values allowed; empty for any
     * @param pattern      regular expression that a text must match completely
     * @param required     for {@code input}
     * @param defaultValue for {@code input}: used when Control-M passes no value
     * @param value        for {@code fixed}
     * @param overridable  for {@code fixed}: whether Control-M may pass another value
     * @param expression   for {@code derived}, such as {@code quarterStart(REPORT_YEAR, REPORT_QUARTER)}
     * @param query        for {@code lookup}: name of the SQL file
     * @param datasource   for {@code lookup}: if it is not the report's own
     */
    public record Parameter(String name, ParameterType type, ParameterSource source, boolean multiple, boolean sensitive,
                            BigDecimal min, BigDecimal max, List<String> allowed, String pattern,
                            boolean required, String defaultValue, String value, boolean overridable,
                            String expression, String query, String datasource) {

        /** Whether Control-M may pass a value. */
        public boolean acceptsInput() {
            return source == ParameterSource.INPUT || overridable;
        }
    }

    /**
     * @param name       what the template calls its rows: {@code {{name.COLUMN}}}
     * @param query      name of the SQL file
     * @param datasource if it is not the report's own
     */
    public record Dataset(String name, String query, String datasource, Shape shape) {
    }

    public enum Shape {
        /** Any number of rows, for a repeated part of the report. */
        ROWS,
        /** Exactly one row, for single values such as a total in the heading. */
        ROW;

        public String label() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /**
     * @param fileName  pattern such as {@code sales_{REPORT_YEAR}_{RUN_TIMESTAMP:yyyyMMddHHmmss}.xlsx}
     * @param maxRows   the most rows all datasets together may have
     * @param whenEmpty what to do if no dataset has data
     */
    public record Output(OutputType type, String template, String fileName, int maxRows, WhenEmpty whenEmpty,
                         TextFormats textFormats) {
        public static final int DEFAULT_MAX_ROWS = 20_000;
    }

    public enum WhenEmpty {
        /** Write the file; its template can say that there is no data. */
        PRODUCE,
        /** Succeed without a file. */
        SKIP,
        /** Fail the run. */
        FAIL
    }

    /**
     * @param target logical name of the folder, resolved by each environment's settings
     * @param path   folders below it, such as {@code all7/{REPORT_YEAR}}; {@code null} for none
     */
    public record Destination(String target, String path) {
    }

    public enum OutputType {
        /** Fills an Excel template. */
        TEMPLATE
    }

    /** Java patterns for dates inside text. */
    public record TextFormats(String date, String dateTime, String time) {
        public static final TextFormats DEFAULT = new TextFormats("yyyy-MM-dd", "yyyy-MM-dd HH:mm:ss", "HH:mm:ss");
    }
}
