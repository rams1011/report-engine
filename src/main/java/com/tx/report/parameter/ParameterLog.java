package com.tx.report.parameter;

import com.tx.report.definition.ReportDefinition;
import com.tx.report.definition.ReportDefinition.Parameter;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/** Parameter values as they appear in the log. Values marked as sensitive never do. */
public final class ParameterLog {

    private static final int MAX_LIST = 20;
    private static final int MAX_TEXT = 200;

    private ParameterLog() {
    }

    /** What Control-M passed, before anything is converted or checked. */
    public static String inputs(ReportDefinition report, Map<String, String> inputs) {
        return inputs.isEmpty() ? "none" : inputs.entrySet().stream()
                .map(input -> input.getKey() + " = " + find(report, input.getKey())
                        .map(parameter -> text(parameter, input.getValue()))
                        // Perhaps a misspelt sensitive one.
                        .orElse("(hidden, not a parameter)"))
                .collect(Collectors.joining(", "));
    }

    /** The values of {@code names} on one line. */
    public static String values(ReportDefinition report, Collection<String> names, Map<String, Object> values) {
        return names.isEmpty() ? "no parameters" : names.stream()
                .map(name -> name + " = " + text(find(report, name).orElseThrow(), values.get(name)))
                .collect(Collectors.joining(", "));
    }

    /** Every parameter with its value and source, one to a line. */
    public static String all(ReportDefinition report, Map<String, Object> values) {
        return report.allParameters().stream()
                .map(parameter -> System.lineSeparator() + "  " + parameter.name() + " = "
                        + text(parameter, values.get(parameter.name())) + " ("
                        + (parameter.name().equals(ReportDefinition.REPORT_ID) ? "built in" : parameter.source().label()) + ")")
                .collect(Collectors.joining());
    }

    private static Optional<Parameter> find(ReportDefinition report, String name) {
        return report.allParameters().stream().filter(parameter -> parameter.name().equals(name)).findFirst();
    }

    private static String text(Parameter parameter, Object value) {
        if (value == null) {
            return "(no value)";
        }
        return parameter.sensitive() ? "(hidden)" : text(value);
    }

    private static String text(Object value) {
        if (value instanceof List<?> list) {
            return list.stream().limit(MAX_LIST).map(ParameterLog::text).collect(Collectors.joining(", ", "[", ""))
                    + (list.size() > MAX_LIST ? ", … " + list.size() + " values]" : "]");
        }
        if (value instanceof String string) {
            // A value must not be able to look like a log line of its own.
            String line = string.replaceAll("\\p{Cntrl}", " ");
            return "'" + (line.length() > MAX_TEXT ? line.substring(0, MAX_TEXT) + "…" : line) + "'";
        }
        return String.valueOf(value);
    }
}
