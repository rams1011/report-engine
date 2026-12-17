package com.tx.report.output.csv;

import com.tx.report.definition.ReportDefinition.Dataset;
import com.tx.report.definition.ReportDefinition.Parameter;
import com.tx.report.definition.ReportDefinition.Shape;
import com.tx.report.parameter.ParameterType;
import com.tx.template.csv.CsvTemplate;
import com.tx.template.csv.CsvValues;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Checks the names in a CSV template against a report's parameters and datasets before any query runs. Columns are
 * only known when the query runs, so a missing column fails the run then.
 */
public final class CsvTemplateNames {

    private static final String ROOT = "@root.";

    private final Map<String, Parameter> parameters = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private final Map<String, Dataset> datasets = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

    /** Creates the check with the report's names, matched ignoring case. */
    private CsvTemplateNames(Map<String, Parameter> parameters, List<Dataset> datasets) {
        this.parameters.putAll(parameters);
        datasets.forEach(dataset -> this.datasets.put(dataset.name(), dataset));
    }

    /**
     * Checks a CSV template against a report.
     *
     * @param template   the parsed template
     * @param parameters the report's parameters by name
     * @param datasets   the report's datasets
     * @return each problem, starting with {@code line N:}; empty when there are none
     */
    public static List<String> problems(CsvTemplate template, Map<String, Parameter> parameters, List<Dataset> datasets) {
        List<String> problems = new ArrayList<>(template.problems());
        CsvTemplateNames names = new CsvTemplateNames(parameters, datasets);
        for (CsvTemplate.Use use : template.uses()) {
            names.check(use).ifPresent(problem -> problems.add("line " + use.line() + ": " + use + ": " + problem));
        }
        return problems;
    }

    /** Checks one name the template uses. */
    private Optional<String> check(CsvTemplate.Use use) {
        boolean rooted = use.path().startsWith(ROOT);
        String[] path = (rooted ? use.path().substring(ROOT.length()) : use.path()).split("\\.");
        String name = path[0];
        Parameter parameter = parameters.get(name);
        Dataset dataset = datasets.get(name);
        if (parameter == null && dataset == null) {
            // Inside #each a name may be a column of the row.
            return rooted || use.within().isEmpty() ? Optional.of(name + " is not a parameter or a dataset") : Optional.empty();
        }
        if (use.block() == CsvTemplate.Kind.EACH) {
            return each(path, parameter, dataset);
        }
        if (parameter != null) {
            return path.length > 1 ? Optional.of(parameter.name() + " is a parameter; it has no fields")
                    : use.block() == null ? format(parameter, use.format()) : Optional.empty();
        }
        if (path.length == 1 && use.block() == null) {
            return Optional.of(name + " is a dataset; use {{" + dataset.name() + ".COLUMN}}");
        }
        return Optional.empty();
    }

    /** Checks that an {@code #each} block opens on a list: a parameter with several values or a dataset of rows. */
    private static Optional<String> each(String[] path, Parameter parameter, Dataset dataset) {
        if (path.length > 1) {
            return Optional.of("a dataset's column is not a list; use {{#each " + path[0] + "}}");
        }
        if (parameter != null) {
            return parameter.multiple() ? Optional.empty()
                    : Optional.of(parameter.name() + " is a parameter with one value, not a list");
        }
        if (dataset.shape() == Shape.ROW) {
            return Optional.of(dataset.name() + " has one row (shape: row); use {{" + dataset.name()
                    + ".COLUMN}} without a block");
        }
        return Optional.empty();
    }

    /** Checks that a format suits the parameter's type; datasets' formats are checked with their values. */
    private static Optional<String> format(Parameter parameter, String format) {
        if (format == null || !CsvValues.isNumberFormat(format) && !CsvValues.isDateFormat(format, false)) {
            return Optional.empty(); // no format, or none at all, which the template's own problems name
        }
        if (parameter.type().isNumber()) {
            return CsvValues.isNumberFormat(format) ? Optional.empty()
                    : Optional.of("'" + format + "' is not a number format such as 0.00 or #,##0.00");
        }
        if (parameter.type().isDate()) {
            return CsvValues.isDateFormat(format, parameter.type() == ParameterType.LOCAL_DATE) ? Optional.empty()
                    : Optional.of("'" + format + "' is not a format for " + parameter.name() + " ("
                    + parameter.type().label() + ")");
        }
        return Optional.of("a format is only for numbers and dates");
    }
}
