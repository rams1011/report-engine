package com.tx.report.definition;

import com.tx.report.DatabaseSettings;
import com.tx.report.data.ApiPath;
import com.tx.report.data.DateField;
import com.tx.report.definition.ReportDefinition.Dataset;
import com.tx.report.definition.ReportDefinition.Destination;
import com.tx.report.definition.ReportDefinition.Output;
import com.tx.report.definition.ReportDefinition.OutputType;
import com.tx.report.definition.ReportDefinition.Parameter;
import com.tx.report.definition.ReportDefinition.TextFormats;
import com.tx.report.output.DestinationFolder;
import com.tx.report.output.FileNamePattern;
import com.tx.report.output.FolderPattern;
import com.tx.report.output.csv.CsvTemplateNames;
import com.tx.report.parameter.Expression;
import com.tx.report.parameter.ParameterSource;
import com.tx.report.parameter.ParameterType;
import com.tx.report.parameter.ParameterValue;
import com.tx.report.parameter.SystemValue;
import com.tx.report.run.CommandLine;
import com.tx.report.run.ReportException;
import com.tx.template.csv.CsvTemplate;
import com.tx.template.excel.ExcelTemplateEngine;
import com.tx.template.exception.TemplateException;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

import static com.tx.report.Text.isBlank;

/** Checks a report definition before anything is queried. It works on the model, so it applies to every store. */
@Component
public class DefinitionValidator {

    /** A valid name; names are used in SQL, in templates and on the command line. */
    private static final Pattern NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    /** A field of an API's JSON answer. */
    private static final String FIELD = "[A-Za-z_$][A-Za-z0-9_$-]*";
    private static final Pattern JSON_FIELD = Pattern.compile(FIELD);
    /** A dotted path of fields in an API's JSON answer. */
    private static final Pattern JSON_PATH = Pattern.compile(FIELD + "(\\." + FIELD + ")*");

    /** The report's own database settings, as the YAML writes them. */
    private static final String DATABASE = "database.";

    /** The rows an Excel sheet can have. */
    private static final int EXCEL_ROWS = 1_048_576;
    /** The most rows a CSV report may have, as all rows are in memory before the file is written. */
    private static final int CSV_ROWS = 1_000_000;
    private static final String EXCEL_EXTENSION = ".xlsx";
    private static final String CSV_EXTENSION = ".csv";

    /** The sources whose parameters may have several values. */
    private static final Set<ParameterSource> MULTIPLE =
            Set.of(ParameterSource.INPUT, ParameterSource.FIXED, ParameterSource.ENVIRONMENT);

    private final ResourceStore resources;

    /**
     * Creates the validator.
     *
     * @param resources the store with the report's SQL and templates
     */
    public DefinitionValidator(ResourceStore resources) {
        this.resources = resources;
    }

    /**
     * Checks a report definition.
     *
     * @param requestedId the report ID Control-M asked for
     * @param report      the definition
     * @throws ReportException with exit code 3, listing every problem
     */
    public void validate(String requestedId, ReportDefinition report) {
        List<String> problems = new ArrayList<>();
        if (!requestedId.equals(report.reportId())) {
            problems.add("reportId is '" + report.reportId() + "', expected '" + requestedId + "'");
        }
        if (isBlank(report.owner())) {
            problems.add("owner is missing");
        }
        // Only a report with a query or lookup on its own data source needs one; one that only calls APIs doesn't.
        if (report.datasources().stream().anyMatch(name -> isBlank(name))) {
            problems.add(DATABASE + "datasource is missing");
        }
        // The environment's own settings were checked at startup, so a timeout that is too short is the report's.
        report.database().tooShort(DATABASE + "connectionTimeoutSeconds", DATABASE + "queryTimeoutSeconds",
                DATABASE + "checkTimeoutSeconds").forEach(name -> problems.add(name + " must be at least "
                + DatabaseSettings.MIN_TIMEOUT.toSeconds()));
        Set<String> names = new HashSet<>();
        Map<String, Parameter> parameters = new LinkedHashMap<>();
        Parameter reportId = report.allParameters().get(0);
        parameters.put(reportId.name(), reportId);
        for (Parameter parameter : report.parameters()) {
            if (checkName("parameter", parameter.name(), names, problems)) {
                checkParameter(parameter, parameters, problems);
                parameters.put(parameter.name(), parameter);
            }
        }
        if (report.datasets().isEmpty()) {
            problems.add("datasets is missing");
        }
        for (Dataset dataset : report.datasets()) {
            if (checkName("dataset", dataset.name(), names, problems)) {
                if (dataset.fromApi()) {
                    checkApi(dataset, parameters, problems);
                } else {
                    checkQuery("dataset " + dataset.name(), dataset.query(), parameters.keySet(), problems);
                }
            }
        }
        if (report.output() == null) {
            problems.add("output is missing");
        } else {
            checkOutput(report, parameters, problems);
        }
        checkDestination(report.destination(), ReportDefinition.nameParameters(parameters), problems);
        if (!problems.isEmpty()) {
            throw ReportException.invalid("The definition of " + requestedId + " has problems", problems);
        }
    }

    /** Checks that the destination has either a target, with an optional path, or a complete folder of its own. */
    private static void checkDestination(Destination destination, Map<String, Parameter> names, List<String> problems) {
        boolean target = destination != null && !isBlank(destination.target());
        boolean folder = destination != null && !isBlank(destination.folder());
        if (target && folder) {
            problems.add("destination has both target and folder; use target for a folder of the environment's settings,"
                    + " or folder for a complete folder of the report's own");
        } else if (folder) {
            if (!isBlank(destination.path())) {
                problems.add("destination.path can't be used with destination.folder; put those folders in destination.folder");
            }
            for (String problem : new DestinationFolder(destination.folder()).problems(names)) {
                problems.add("destination.folder: " + problem);
            }
        } else if (target) {
            for (String problem : new FolderPattern(destination.path()).problems(names)) {
                problems.add("destination.path: " + problem);
            }
        } else {
            problems.add("destination needs a target (a folder of the environment's settings) or a folder (a complete"
                    + " folder of the report's own)");
        }
    }

    /**
     * Checks that a name is valid and not used twice; templates ignore case, so names that differ only in case would
     * hide each other.
     */
    private static boolean checkName(String kind, String name, Set<String> names, List<String> problems) {
        if (name == null || !NAME.matcher(name).matches()) {
            problems.add(kind + " name '" + name + "' must consist of letters, digits and _, and not start with a digit");
            return false;
        }
        if (CommandLine.RESERVED.contains(name.toUpperCase(Locale.ROOT))) {
            problems.add(name + " is used by the engine itself; choose another name");
            return false;
        }
        if (!names.add(name.toLowerCase(Locale.ROOT))) {
            problems.add("the name " + name + " is used more than once");
            return false;
        }
        return true;
    }

    /** Checks one parameter against its source's rules. */
    private void checkParameter(Parameter p, Map<String, Parameter> earlier, List<String> problems) {
        ParameterSource source = p.source();
        if ((p.required() || p.defaultValue() != null) && source != ParameterSource.INPUT) {
            problems.add(p.name() + ": required and default are only for source input");
        }
        if (p.value() != null && source != ParameterSource.FIXED) {
            problems.add(p.name() + ": value is only for source fixed");
        }
        if (p.expression() != null && source != ParameterSource.DERIVED) {
            problems.add(p.name() + ": expression is only for source derived");
        }
        if (p.overridable() && source != ParameterSource.FIXED) {
            problems.add(p.name() + ": overridable is only for source fixed");
        }
        if ((p.query() != null || p.datasource() != null) && source != ParameterSource.LOOKUP) {
            problems.add(p.name() + ": query, sql and datasource are only for source lookup");
        }
        if (p.multiple() && !MULTIPLE.contains(source)) {
            problems.add(p.name() + ": multiple is only for the sources input, fixed and environment");
        }
        checkRules(p, problems);
        switch (source) {
            case INPUT -> {
                if (p.defaultValue() != null) {
                    checkValue(p, p.defaultValue(), problems);
                } else if (p.multiple() && !p.required()) {
                    // IN (NULL) finds nothing: the report would be empty without any error.
                    problems.add(p.name() + ": a parameter with several values must be required or have a default");
                }
            }
            case FIXED -> {
                if (p.value() == null) {
                    problems.add(p.name() + ": value is missing");
                } else {
                    checkValue(p, p.value(), problems);
                }
            }
            case SYSTEM -> SystemValue.find(p.name()).ifPresentOrElse(value -> {
                if (value.type() != p.type()) {
                    problems.add(p.name() + ": type must be " + value.type().label());
                }
            }, () -> problems.add(p.name() + " is not a system value; use one of " + SystemValue.names()));
            case DERIVED -> checkExpression(p, earlier, problems);
            case LOOKUP -> checkQuery(p.name(), p.query(), earlier.keySet(), problems);
            case ENVIRONMENT -> {
                // Its value belongs to the server, not to the definition.
            }
        }
    }

    /** Checks a parameter's minimum, maximum, allowed values and pattern. */
    private static void checkRules(Parameter p, List<String> problems) {
        if ((p.min() != null || p.max() != null) && !p.type().isNumber()) {
            problems.add(p.name() + ": min and max are only for numbers");
        }
        if (p.min() != null && p.max() != null && p.min().compareTo(p.max()) > 0) {
            problems.add(p.name() + ": min is greater than max");
        }
        for (String allowed : p.allowed()) {
            if (isBlank(allowed)) {
                problems.add(p.name() + ": allowed has an empty value");
            } else {
                collect(p, problems, () -> p.type().parse(allowed));
            }
        }
        if (p.pattern() != null) {
            if (p.type() != ParameterType.STRING) {
                problems.add(p.name() + ": pattern is only for type String");
            }
            collect(p, problems, () -> Pattern.compile(p.pattern()));
        }
    }

    /** Checks that a value written in the definition is valid for the parameter. */
    private static void checkValue(Parameter parameter, String text, List<String> problems) {
        try {
            ParameterValue.parse(parameter, text);
        } catch (IllegalArgumentException invalid) {
            problems.add(parameter.name() + ": " + (parameter.sensitive() ? ParameterValue.HIDDEN_PROBLEM : invalid.getMessage()));
        }
    }

    /** Runs a check and adds its failure to the problems. */
    private static void collect(Parameter parameter, List<String> problems, Runnable check) {
        try {
            check.run();
        } catch (IllegalArgumentException invalid) {
            problems.add(parameter.name() + ": " + invalid.getMessage());
        }
    }

    /** Checks a derived parameter's expression with sample values of the parameters it uses. */
    private static void checkExpression(Parameter parameter, Map<String, Parameter> earlier, List<String> problems) {
        if (isBlank(parameter.expression())) {
            problems.add(parameter.name() + ": expression is missing");
            return;
        }
        collect(parameter, problems, () -> {
            Map<String, Object> samples = new LinkedHashMap<>();
            for (String used : Expression.parse(parameter.expression()).parameters()) {
                if (!earlier.containsKey(used)) {
                    throw new IllegalArgumentException(used + " is not a parameter defined above it");
                }
                if (earlier.get(used).sensitive() && !parameter.sensitive()) {
                    throw new IllegalArgumentException("uses " + used + ", which is sensitive; add sensitive: true here too");
                }
                samples.put(used, ParameterValue.sample(earlier.get(used)));
            }
            ParameterValue.derive(parameter, samples);
        });
    }

    /** Checks that a query's SQL can be read, only reads data and uses only parameters defined before it. */
    private void checkQuery(String what, SqlSource query, Set<String> parameters, List<String> problems) {
        if (query == null) {
            problems.add(what + ": query is missing; it names a SQL file, or use sql with the SQL itself");
            return;
        }
        boolean inFile = query.file() != null;
        String content = inFile ? read(query.file(), what + ": query", resources::readText, problems) : query.text();
        if (content == null) {
            return;
        }
        String where = inFile ? query.file() : what + ": sql";
        SqlText sql = new SqlText(content);
        sql.problem().ifPresent(problem -> problems.add(where + " " + problem));
        if (!inFile && SqlText.isCutByComment(content)) {
            problems.add(where + " is one line, so its -- comment hides everything after it; start it with | (not >) to keep"
                    + " the line breaks, or use /* */");
        }
        for (String used : sql.parameters()) {
            if (!parameters.contains(used)) {
                problems.add(where + " uses :" + used + ", which is not a parameter"
                        + (what.startsWith("dataset ") ? "" : " defined above " + what));
            }
        }
    }

    /** Checks a dataset's API call: its path, rows and date fields. */
    private static void checkApi(Dataset dataset, Map<String, Parameter> parameters, List<String> problems) {
        String what = "dataset " + dataset.name() + ": ";
        ReportDefinition.ApiCall call = dataset.api();
        if (dataset.query() != null) {
            problems.add(what + "use either query, sql or api, not several of them");
        }
        if (dataset.datasource() != null) {
            problems.add(what + "datasource is only for a query");
        }
        if (isBlank(call.api())) {
            problems.add(what + "api is missing; it names an API in the environment's settings (report.apis)");
        }
        if (isBlank(call.path())) {
            problems.add(what + "path is missing, such as /v1/policies?year={REPORT_YEAR}");
        } else {
            new ApiPath(call.path()).problems(parameters).forEach(problem -> problems.add(what + "path: " + problem));
        }
        if (call.rows() != null && !JSON_PATH.matcher(call.rows()).matches()) {
            problems.add(what + "rows '" + call.rows() + "' must be field names joined by dots, such as data.items");
        }
        for (String entry : call.dates()) {
            DateField field = entry == null ? null : DateField.of(entry);
            if (field == null || !JSON_FIELD.matcher(field.name()).matches()) {
                problems.add(what + "dates: '" + entry + "' must be a field name of the rows, such as EFFECTIVE_DATE,"
                        + " or a name and a pattern, such as \"PAID_ON:dd/MM/yyyy\"");
            } else {
                field.problem().ifPresent(problem -> problems.add(what + "dates: " + entry + ": " + problem));
            }
        }
    }

    /** Checks the output: its template and its placeholder formats, file name and row limit. */
    private void checkOutput(ReportDefinition report, Map<String, Parameter> parameters, List<String> problems) {
        Output output = report.output();
        boolean csv = output.type() == OutputType.CSV;
        if (csv) {
            checkCsvTemplate(report, parameters, problems);
        } else {
            byte[] template = read(output.template(), "output.template", resources::read, problems);
            if (template != null) {
                checkExcelFormats(output.template(), template, problems);
            }
            if (output.csv() != null) {
                problems.add("output.csv is only for type CSV");
            }
        }
        String extension = csv ? CSV_EXTENSION : EXCEL_EXTENSION;
        if (isBlank(output.fileName())) {
            problems.add("output.fileName is missing");
        } else {
            for (String problem : new FileNamePattern(output.fileName()).problems(ReportDefinition.nameParameters(parameters))) {
                problems.add("output.fileName: " + problem);
            }
            if (!output.fileName().endsWith(extension)) {
                problems.add("output.fileName must end with " + extension + (csv ? " for type CSV" : ""));
            }
        }
        if (csv && (output.maxRows() < 1 || output.maxRows() > CSV_ROWS)) {
            problems.add("output.maxRows must be from 1 to " + CSV_ROWS + " for type CSV, as all rows are held in memory");
        } else if (!csv && (output.maxRows() < 1 || output.maxRows() > EXCEL_ROWS)) {
            problems.add("output.maxRows must be from 1 to " + EXCEL_ROWS + ", the most that fit on an Excel sheet");
        }
        TextFormats formats = output.textFormats();
        for (String pattern : List.of(formats.date(), formats.dateTime(), formats.time())) {
            try {
                DateTimeFormatter.ofPattern(pattern);
            } catch (IllegalArgumentException invalid) {
                problems.add("output.textFormats: '" + pattern + "' is not a date pattern");
            }
        }
    }

    /** Checks the formats of an Excel template's placeholders, such as {@code {{YTD_END:dd/MM/yyyy}}}. */
    private static void checkExcelFormats(String name, byte[] template, List<String> problems) {
        try {
            ExcelTemplateEngine.formatProblems(new ByteArrayInputStream(template))
                    .forEach(problem -> problems.add(name + ", " + problem));
        } catch (TemplateException unreadable) {
            problems.add("output.template: " + unreadable.getMessage());
        }
    }

    /** Checks the CSV settings and the names the CSV template uses. */
    private void checkCsvTemplate(ReportDefinition report, Map<String, Parameter> parameters, List<String> problems) {
        Output output = report.output();
        ReportDefinition.Csv csv = output.csvOrDefault();
        if (csv.bom() && csv.encoding() != ReportDefinition.Encoding.UTF_8) {
            problems.add("output.csv.bom is only for encoding UTF-8");
        }
        if (output.template() == null) {
            checkPlainCsv(report, problems);
            return;
        }
        String text = read(output.template(), "output.template", resources::readText, problems);
        if (text != null) {
            CsvTemplateNames.problems(CsvTemplate.parse(text, csv.delimiter().character()), parameters, report.datasets())
                    .forEach(problem -> problems.add(output.template() + ", " + problem));
        }
    }

    /** Checks a CSV report without a template, which must have exactly one dataset, from a query. */
    private static void checkPlainCsv(ReportDefinition report, List<String> problems) {
        List<Dataset> datasets = report.datasets();
        if (datasets.size() > 1) {
            problems.add("output.template is missing; without a template a CSV report has exactly one dataset, but this"
                    + " one has " + datasets.size());
        } else if (datasets.size() == 1) {
            Dataset dataset = datasets.get(0);
            if (dataset.fromApi()) {
                problems.add("output.template is missing; without a template the dataset must come from a query, but "
                        + dataset.name() + " comes from an API");
            } else if (dataset.shape() == ReportDefinition.Shape.ROW) {
                problems.add("output.template is missing; without a template the dataset must have shape rows, but "
                        + dataset.name() + " has shape row");
            }
        }
    }

    /** Reads a file of the report; adds a problem and returns {@code null} when it is missing or cannot be read. */
    private static <T> T read(String name, String what, Function<String, T> reader, List<String> problems) {
        if (isBlank(name)) {
            problems.add(what + " is missing");
            return null;
        }
        try {
            return reader.apply(name);
        } catch (ReportException missing) {
            problems.add(what + ": " + missing.getMessage());
            return null;
        }
    }
}
