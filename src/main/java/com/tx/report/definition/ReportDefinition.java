package com.tx.report.definition;

import com.tx.report.DatabaseSettings;
import com.tx.report.parameter.ParameterSource;
import com.tx.report.parameter.ParameterType;

import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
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

    /** The database a dataset reads: its own, or else the report's. {@code null} for a dataset from an API. */
    public String datasourceOf(Dataset dataset) {
        if (dataset.fromApi()) {
            return null;
        }
        return ownOrReports(dataset.datasource());
    }

    /**
     * Every data source that the report's queries use. Holds {@code null} if a query would use the report's data source
     * and it has none.
     */
    public Set<String> datasources() {
        Set<String> names = new LinkedHashSet<>();
        parameters.stream().filter(p -> p.source() == ParameterSource.LOOKUP).map(this::datasourceOf).forEach(names::add);
        datasets.stream().filter(dataset -> !dataset.fromApi()).map(this::datasourceOf).forEach(names::add);
        return names;
    }

    /** Every API that the report's datasets call. */
    public Set<String> apis() {
        Set<String> names = new LinkedHashSet<>();
        datasets.stream().filter(Dataset::fromApi).map(dataset -> dataset.api().api()).forEach(names::add);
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
     * @param query      name of the SQL file; {@code null} for a dataset from an API
     * @param datasource if it is not the report's own
     * @param api        the call that gives the rows instead of a query; {@code null} for a query
     */
    public record Dataset(String name, String query, String datasource, Shape shape, ApiCall api) {

        /** A dataset from a query. */
        public Dataset(String name, String query, String datasource, Shape shape) {
            this(name, query, datasource, shape, null);
        }

        public boolean fromApi() {
            return api != null;
        }
    }

    /**
     * A call to a web API that answers with JSON: a list of objects, one row each, or one object.
     *
     * @param api   the API's name in the environment's settings ({@code report.apis})
     * @param path  added to the API's address, with {@code {NAME}} for parameters: {@code /v1/policies?year={REPORT_YEAR}}
     * @param rows  where the rows are in the answer, such as {@code data.items}; {@code null} for the whole answer
     * @param dates the fields whose text is a date or date and time, read as such
     */
    public record ApiCall(String api, String path, String rows, List<String> dates) {

        public ApiCall {
            dates = dates == null ? List.of() : List.copyOf(dates);
        }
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
     * @param fileName  pattern such as {@code quicksolver_all7_ytd_{REPORT_YEAR}{REPORT_MONTH:00}.xlsx}
     * @param maxRows   the most rows all datasets together may have
     * @param whenEmpty what to do if no dataset has data
     * @param csv       how a CSV file is written; {@code null} if the definition does not say, which for a CSV file
     *                  means {@link Csv#DEFAULT}
     */
    public record Output(OutputType type, String template, String fileName, int maxRows, WhenEmpty whenEmpty,
                         TextFormats textFormats, Csv csv) {
        public static final int DEFAULT_MAX_ROWS = 20_000;

        /** How a CSV file is written, with the defaults for what the definition does not say. */
        public Csv csvOrDefault() {
            return csv == null ? Csv.DEFAULT : csv;
        }
    }

    /**
     * How a CSV file is written.
     *
     * @param bom             a UTF-8 byte-order mark first, so that Excel reads the file as UTF-8
     * @param protectFormulas a text value that a spreadsheet would run as a formula gets a {@code '} first
     */
    public record Csv(Delimiter delimiter, Encoding encoding, boolean bom, LineEnding lineEnding, boolean protectFormulas) {
        public static final Csv DEFAULT = new Csv(Delimiter.COMMA, Encoding.UTF_8, false, LineEnding.CRLF, true);
    }

    public enum Delimiter {
        COMMA(",", ','), SEMICOLON(";", ';'), PIPE("|", '|'), TAB("TAB", '\t');

        private final String label;
        private final char character;

        Delimiter(String label, char character) {
            this.label = label;
            this.character = character;
        }

        public String label() {
            return label;
        }

        public char character() {
            return character;
        }
    }

    public enum Encoding {
        UTF_8(StandardCharsets.UTF_8), WINDOWS_1252(Charset.forName("windows-1252"));

        private final Charset charset;

        Encoding(Charset charset) {
            this.charset = charset;
        }

        public String label() {
            return charset.name();
        }

        public Charset charset() {
            return charset;
        }
    }

    public enum LineEnding {
        CRLF("\r\n"), LF("\n");

        private final String text;

        LineEnding(String text) {
            this.text = text;
        }

        public String text() {
            return text;
        }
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
        EXCEL,
        /** Fills a CSV template, a text file with the same placeholders. */
        CSV
    }

    /** Java patterns for dates inside text. */
    public record TextFormats(String date, String dateTime, String time) {
        public static final TextFormats DEFAULT = new TextFormats("yyyy-MM-dd", "yyyy-MM-dd HH:mm:ss", "HH:mm:ss");
    }
}
