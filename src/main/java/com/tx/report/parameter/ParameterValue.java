package com.tx.report.parameter;

import com.tx.report.definition.ReportDefinition.Parameter;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Converts a parameter's text and checks its value against the rules in its definition. */
public final class ParameterValue {

    /** SQL Server allows about 2,100 values in one query; this leaves room for the other parameters. */
    static final int MAX_LIST = 2_000;

    /** Instead of any message that could contain the value of a sensitive parameter. */
    public static final String HIDDEN_PROBLEM = "its value is not valid (hidden because the parameter is sensitive)";

    private ParameterValue() {
    }

    /**
     * The typed and checked value; a list for a parameter with {@code multiple}, written as {@code MA,NH,VT}.
     *
     * @throws IllegalArgumentException saying what is wrong
     */
    public static Object parse(Parameter parameter, String text) {
        if (!parameter.multiple()) {
            return check(parameter, parameter.type().parse(text));
        }
        List<Object> values = new ArrayList<>();
        for (String part : text.split(",", -1)) {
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

    /** Any value of the parameter's type, for checking a definition. It need not follow the parameter's rules. */
    public static Object sample(Parameter parameter) {
        Object sample = parameter.type().sample();
        return parameter.multiple() ? List.of(sample) : sample;
    }

    /** Returns {@code value} if it follows the parameter's rules. {@code null} always does. */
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

    /** 1.5 and 1.50 are the same number. */
    private static boolean same(Object a, Object b) {
        return a instanceof BigDecimal x && b instanceof BigDecimal y ? x.compareTo(y) == 0 : Objects.equals(a, b);
    }
}
