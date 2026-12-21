package com.tx.report.definition;

import com.tx.report.DatabaseSettings;
import com.tx.report.parameter.ParameterSource;
import com.tx.report.parameter.ParameterType;

import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * A report's definition, whatever store it came from.
 *
 * @param reportId    the report's ID
 * @param owner       who looks after the report
 * @param datasource  logical name of the database, resolved by each server's settings
 * @param database    how the report uses its databases: the environment's {@code report.database} settings, with
 *                    the report's own {@code database:} block in their place
 * @param parameters  the parameters, in the order they are resolved
 * @param datasets    the datasets, in the order they are run
 * @param output      the file to write
 * @param destination where the file goes
 */
public record ReportDefinition(String reportId, String owner, String datasource, DatabaseSettings database,
                               List<Parameter> parameters, List<Dataset> datasets, Output output,
                               Destination destination) {

    /** The parameter every report has without declaring it. */
    public static final String REPORT_ID = "REPORT_ID";

    /** The environment's name, which file and folder names may use as {@code {REPORT_ENV}}. */
    public static final String REPORT_ENV = "REPORT_ENV";

    /** Returns the parameters every report has, then the declared ones. */
    public List<Parameter> allParameters() {
        List<Parameter> all = new ArrayList<>();
        all.add(new Parameter(REPORT_ID, ParameterType.STRING, ParameterSource.FIXED, false, false, null, null, List.of(),
                null, false, null, reportId, false, null, null, null));
        all.addAll(parameters);
        return all;
    }

    /**
     * Returns the parameters that file and folder names may use: every parameter of the report and {@code REPORT_ENV}.
     *
     * @param parameters the report's parameters by name, REPORT_ID included
     * @return the names' parameters by name
     */
    public static Map<String, Parameter> nameParameters(Map<String, Parameter> parameters) {
        Map<String, Parameter> names = new LinkedHashMap<>(parameters);
        names.put(REPORT_ENV, new Parameter(REPORT_ENV, ParameterType.STRING, ParameterSource.FIXED, false, false, null, null,
                List.of(), null, false, null, null, false, null, null, null));
        return names;
    }

    /** Finds a parameter by name, REPORT_ID included. */
    public Optional<Parameter> parameter(String name) {
        return allParameters().stream().filter(parameter -> parameter.name().equals(name)).findFirst();
    }

    /** Returns the database a dataset reads: its own, else the report's; {@code null} for a dataset from an API. */
    public String datasourceOf(Dataset dataset) {
        if (dataset.fromApi()) {
            return null;
        }
        return ownOrReports(dataset.datasource());
    }

    /**
     * Returns every database the report's queries use. It holds {@code null} when a query would use the report's
     * database and the report has none.
     */
    public Set<String> datasources() {
        Set<String> names = new LinkedHashSet<>();
        parameters.stream().filter(p -> p.source() == ParameterSource.LOOKUP).map(this::datasourceOf).forEach(names::add);
        datasets.stream().filter(dataset -> !dataset.fromApi()).map(this::datasourceOf).forEach(names::add);
        return names;
    }

    /** Returns every API the report's datasets call. */
    public Set<String> apis() {
        Set<String> names = new LinkedHashSet<>();
        datasets.stream().filter(Dataset::fromApi).map(dataset -> dataset.api().api()).forEach(names::add);
        return names;
    }

    /** Returns the database a {@code lookup} parameter reads: its own, else the report's. */
    public String datasourceOf(Parameter parameter) {
        return ownOrReports(parameter.datasource());
    }

    /** Returns the given database, or the report's when it is {@code null}. */
    private String ownOrReports(String own) {
        return own == null ? datasource : own;
    }

    /**
     * A report parameter.
     *
     * @param name         the parameter's name
     * @param type         the type of its value
     * @param source       where its value comes from
     * @param multiple     whether the value is a list, written as {@code MA,NH,VT}
     * @param sensitive    whether its value must not appear in logs, messages and file names
     * @param min          the smallest number allowed
     * @param max          the largest number allowed
     * @param allowed      the only values allowed; empty for any
     * @param pattern      regular expression that a text must match completely
     * @param required     for {@code input}
     * @param defaultValue for {@code input}: used when Control-M passes no value
     * @param value        for {@code fixed}
     * @param overridable  for {@code fixed}: whether Control-M may pass another value
     * @param expression   for {@code derived}, such as {@code quarterStart(REPORT_YEAR, REPORT_QUARTER)}
     * @param query        for {@code lookup}: the SQL, in a file or in the definition
     * @param datasource   for {@code lookup}: if it is not the report's own
     */
    public record Parameter(String name, ParameterType type, ParameterSource source, boolean multiple, boolean sensitive,
                            BigDecimal min, BigDecimal max, List<String> allowed, String pattern,
                            boolean required, String defaultValue, String value, boolean overridable,
                            String expression, SqlSource query, String datasource) {

        /** Tells whether Control-M may pass a value. */
        public boolean acceptsInput() {
            return source == ParameterSource.INPUT || overridable;
        }
    }

    /**
     * A set of rows for the report, from a query or an API.
     *
     * @param name       what the template calls its rows: {@code {{name.COLUMN}}}
     * @param query      the SQL, in a file or in the definition; {@code null} for a dataset from an API
     * @param datasource the database, if it is not the report's own
     * @param shape      whether it gives any number of rows or exactly one
     * @param api        the call that gives the rows instead of a query; {@code null} for a query
     */
    public record Dataset(String name, SqlSource query, String datasource, Shape shape, ApiCall api) {

        /** Creates a dataset from a query. */
        public Dataset(String name, SqlSource query, String datasource, Shape shape) {
            this(name, query, datasource, shape, null);
        }

        /** Tells whether the rows come from an API. */
        public boolean fromApi() {
            return api != null;
        }
    }

    /**
     * A call to a web API that answers with JSON: a list of objects, one row each, or one object.
     *
     * @param api   the API's name in the environment's settings ({@code report.apis})
     * @param path  added to the API's address, with {@code {NAME}} for parameters
     * @param rows  where the rows are in the answer, such as {@code data.items}; {@code null} for the whole answer
     * @param dates the fields whose text is read as a date or date-time
     */
    public record ApiCall(String api, String path, String rows, List<String> dates) {

        /** Copies the date fields; none when not set. */
        public ApiCall {
            dates = dates == null ? List.of() : List.copyOf(dates);
        }
    }

    /** How many rows a dataset gives. */
    public enum Shape {
        /** Any number of rows, for a repeated part of the report. */
        ROWS,
        /** Exactly one row, for single values such as a total in the heading. */
        ROW;

        /** Returns the shape as written in a definition. */
        public String label() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /**
     * The file a report writes.
     *
     * @param type        the kind of file
     * @param template    the template file; {@code null} for a CSV file without one
     * @param fileName    pattern such as {@code all7_ytd_{REPORT_YEAR}{REPORT_MONTH:00}.xlsx}
     * @param maxRows     the most rows all datasets together may have
     * @param whenEmpty   what to do if no dataset has data
     * @param textFormats how dates are written inside text
     * @param csv       how a CSV file is written; {@code null} if the definition does not say, which for a CSV file
     *                  means {@link Csv#DEFAULT}
     */
    public record Output(OutputType type, String template, String fileName, int maxRows, WhenEmpty whenEmpty,
                         TextFormats textFormats, Csv csv) {
        /** The row limit when the definition sets none. */
        public static final int DEFAULT_MAX_ROWS = 20_000;

        /** Returns how a CSV file is written, with the defaults when the definition does not say. */
        public Csv csvOrDefault() {
            return csv == null ? Csv.DEFAULT : csv;
        }
    }

    /**
     * How a CSV file is written.
     *
     * @param delimiter       the character between fields
     * @param encoding        the file's character set
     * @param bom             a UTF-8 byte-order mark first, so that Excel reads the file as UTF-8
     * @param lineEnding      the line separator
     * @param protectFormulas a text value that a spreadsheet would run as a formula gets a {@code '} first
     */
    public record Csv(Delimiter delimiter, Encoding encoding, boolean bom, LineEnding lineEnding, boolean protectFormulas) {
        /** Comma, UTF-8 without a byte-order mark, CRLF, formulas protected. */
        public static final Csv DEFAULT = new Csv(Delimiter.COMMA, Encoding.UTF_8, false, LineEnding.CRLF, true);
    }

    /** The characters a CSV file can have between fields. */
    public enum Delimiter {
        COMMA(",", ','), SEMICOLON(";", ';'), PIPE("|", '|'), TAB("TAB", '\t');

        private final String label;
        private final char character;

        /** Defines a delimiter by how a definition writes it and the character itself. */
        Delimiter(String label, char character) {
            this.label = label;
            this.character = character;
        }

        /** Returns the delimiter as written in a definition. */
        public String label() {
            return label;
        }

        /** Returns the delimiter character. */
        public char character() {
            return character;
        }
    }

    /** The character sets a CSV file can have. */
    public enum Encoding {
        UTF_8(StandardCharsets.UTF_8), WINDOWS_1252(Charset.forName("windows-1252"));

        private final Charset charset;

        /** Defines an encoding by its character set. */
        Encoding(Charset charset) {
            this.charset = charset;
        }

        /** Returns the encoding as written in a definition. */
        public String label() {
            return charset.name();
        }

        /** Returns the character set. */
        public Charset charset() {
            return charset;
        }
    }

    /** The line separators a CSV file can have. */
    public enum LineEnding {
        CRLF("\r\n"), LF("\n");

        private final String text;

        /** Defines a line ending by its characters. */
        LineEnding(String text) {
            this.text = text;
        }

        /** Returns the line separator's characters. */
        public String text() {
            return text;
        }
    }

    /** What a run does when no dataset has data. */
    public enum WhenEmpty {
        /** Write the file; its template can say that there is no data. */
        PRODUCE,
        /** Succeed without a file. */
        SKIP,
        /** Fail the run. */
        FAIL
    }

    /**
     * Where a report's file goes: a folder of the environment's settings, or a complete folder of the report's own.
     *
     * @param target logical name of the folder, resolved by each environment's settings; {@code null} with {@code folder}
     * @param path   folders below it, such as {@code all7/{REPORT_YEAR}}; {@code null} for none
     * @param folder the complete folder, such as {@code //server/reports/{REPORT_ENV}/all7}; {@code null} with
     *               {@code target}
     */
    public record Destination(String target, String path, String folder) {
    }

    /** The kinds of file a report can write. */
    public enum OutputType {
        /** Fills an Excel template. */
        EXCEL,
        /** Fills a CSV template, a text file with the same placeholders. */
        CSV
    }

    /**
     * Java patterns for dates written inside text.
     *
     * @param date     the pattern for dates
     * @param dateTime the pattern for date-times
     * @param time     the pattern for times
     */
    public record TextFormats(String date, String dateTime, String time) {
        /** ISO-like patterns, used when the definition sets none. */
        public static final TextFormats DEFAULT = new TextFormats("yyyy-MM-dd", "yyyy-MM-dd HH:mm:ss", "HH:mm:ss");
    }
}
