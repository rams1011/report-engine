package com.tx.report.parameter;

import com.tx.report.definition.ReportDefinition;
import com.tx.report.definition.ReportDefinition.Parameter;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Writes parameter values for the log. Sensitive values are never written. */
public final class ParameterLog {

    private static final int MAX_LIST = 20;
    private static final int MAX_TEXT = 200;

    private ParameterLog() {
    }

    /**
     * Describes what Control-M passed, before anything is converted or checked.
     *
     * @param report the report
     * @param inputs the input values by name
     * @return the inputs on one line, with sensitive values hidden
     */
    public static String inputs(ReportDefinition report, Map<String, String> inputs) {
        return inputs.isEmpty() ? "none" : inputs.entrySet().stream()
                .map(input -> input.getKey() + " = " + report.parameter(input.getKey())
                        .map(parameter -> text(parameter, input.getValue()))
                        // Perhaps a misspelt sensitive one.
                        .orElse("(hidden, not a parameter)"))
                .collect(Collectors.joining(", "));
    }

    /**
     * Describes some parameters' values on one line.
     *
     * @param report the report
     * @param names  the parameters to describe
     * @param values the parameter values by name
     * @return the values, with sensitive ones hidden
     */
    public static String values(ReportDefinition report, Collection<String> names, Map<String, Object> values) {
        return names.isEmpty() ? "no parameters" : names.stream()
                .map(name -> name + " = " + text(report.parameter(name).orElseThrow(), values.get(name)))
                .collect(Collectors.joining(", "));
    }

    /**
     * Describes every parameter with its value and source, one to a line.
     *
     * @param report the report
     * @param values the parameter values by name
     * @return the description, with sensitive values hidden
     */
    public static String all(ReportDefinition report, Map<String, Object> values) {
        return report.allParameters().stream()
                .map(parameter -> System.lineSeparator() + "  " + parameter.name() + " = "
                        + text(parameter, values.get(parameter.name())) + " ("
                        + (parameter.name().equals(ReportDefinition.REPORT_ID) ? "built in" : parameter.source().label()) + ")")
                .collect(Collectors.joining());
    }

    /** Returns a parameter's value for the log, or {@code (hidden)} when it is sensitive. */
    private static String text(Parameter parameter, Object value) {
        if (value == null) {
            return "(no value)";
        }
        return parameter.sensitive() ? "(hidden)" : text(value);
    }

    /** Returns a value for the log, shortening long lists and text. */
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
