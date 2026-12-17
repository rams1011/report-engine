package com.tx.report.parameter;

import com.tx.report.definition.ReportDefinition;
import com.tx.report.definition.ReportDefinition.Parameter;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Converts a parameter's text and checks its value against the rules in its definition. */
public final class ParameterValue {

    /** SQL Server allows about 2,100 values in one query; this leaves room for the other parameters. */
    static final int MAX_LIST = 2_000;

    /** Separates the values of a list, as in {@code MA,NH,VT}. */
    private static final String LIST_SEPARATOR = ",";

    /** Replaces any message that could contain a sensitive parameter's value. */
    public static final String HIDDEN_PROBLEM = "its value is not valid (hidden because the parameter is sensitive)";

    private ParameterValue() {
    }

    /**
     * Converts a parameter's text to its type and checks it against the parameter's rules.
     *
     * @param parameter the parameter
     * @param text      the text, such as {@code MA,NH,VT} for a parameter with {@code multiple}
     * @return the value, or a list of values for a parameter with {@code multiple}
     * @throws IllegalArgumentException saying what is wrong
     */
    public static Object parse(Parameter parameter, String text) {
        if (!parameter.multiple()) {
            return check(parameter, parameter.type().parse(text));
        }
        List<Object> values = new ArrayList<>();
        for (String part : text.split(LIST_SEPARATOR, -1)) {
            if (part.isBlank()) {
                throw new IllegalArgumentException("'" + text + "' has an empty value between its commas");
            }
            values.add(check(parameter, parameter.type().parse(part.trim())));
        }
        if (values.size() > MAX_LIST) {
            throw new IllegalArgumentException("has " + values.size() + " values; at most " + MAX_LIST + " are possible");
        }
        return List.copyOf(values);
    }

    /**
     * Returns any value of the parameter's type, for checking a definition. It need not follow the parameter's rules.
     *
     * @param parameter the parameter
     * @return a sample value
     */
    public static Object sample(Parameter parameter) {
        Object sample = parameter.type().sample();
        return parameter.multiple() ? List.of(sample) : sample;
    }

    /**
     * Returns a sample value for every parameter of the report, REPORT_ID too.
     *
     * @param report the report
     * @return sample values by name
     */
    public static Map<String, Object> samples(ReportDefinition report) {
        Map<String, Object> samples = new LinkedHashMap<>();
        report.allParameters().forEach(parameter -> samples.put(parameter.name(), sample(parameter)));
        return samples;
    }

    /**
     * Calculates a {@code derived} parameter's expression, without checking the parameter's rules.
     *
     * @param parameter the derived parameter
     * @param earlier   the values of the parameters above it, by name
     * @return the value, or {@code null} when a value it uses is missing
     * @throws IllegalArgumentException if the expression is not valid or does not give the parameter's type
     */
    public static Object derive(Parameter parameter, Map<String, Object> earlier) {
        Object result = Expression.parse(parameter.expression()).evaluate(earlier);
        if (result != null && !parameter.type().accepts(result)) {
            throw new IllegalArgumentException(parameter.expression() + " does not give a " + parameter.type().label());
        }
        return result;
    }

    /**
     * Checks a value against the parameter's minimum, maximum, allowed values and pattern.
     *
     * @param parameter the parameter
     * @param value     the value; {@code null} always passes
     * @return the value
     * @throws IllegalArgumentException if the value breaks a rule
     */
    static Object check(Parameter parameter, Object value) {
        if (value instanceof Number number) {
            BigDecimal exact = new BigDecimal(number.toString());
            if (parameter.min() != null && exact.compareTo(parameter.min()) < 0) {
                throw new IllegalArgumentException(value + " is below the minimum of " + parameter.min().toPlainString());
            }
            if (parameter.max() != null && exact.compareTo(parameter.max()) > 0) {
                throw new IllegalArgumentException(value + " is above the maximum of " + parameter.max().toPlainString());
            }
        }
        if (value != null && !parameter.allowed().isEmpty()
                && parameter.allowed().stream().noneMatch(text -> same(parameter.type().parse(text), value))) {
            throw new IllegalArgumentException("'" + value + "' is not one of " + String.join(", ", parameter.allowed()));
        }
        if (parameter.pattern() != null && value instanceof String text && !text.matches(parameter.pattern())) {
            throw new IllegalArgumentException("'" + value + "' does not match the pattern " + parameter.pattern());
        }
        return value;
    }

    /** Tells whether two values are equal, treating 1.5 and 1.50 as the same number. */
    private static boolean same(Object a, Object b) {
        return a instanceof BigDecimal x && b instanceof BigDecimal y ? x.compareTo(y) == 0 : Objects.equals(a, b);
    }
}
