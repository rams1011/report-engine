package com.tx.report.parameter;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The expression of a {@code derived} parameter: a function whose arguments are parameter names, whole
 * numbers, 'text' or further functions, such as {@code format(monthEnd(REPORT_YEAR, REPORT_MONTH), 'MM/yyyy')}.
 */
public final class Expression {

    private static final Pattern TOKEN = Pattern.compile("\\s*([A-Za-z_]\\w*|-?\\d+|'[^']*'|[(),])\\s*");

    private final String text;
    private final List<String> tokens = new ArrayList<>();
    private int position;
    private final Set<String> parameters = new LinkedHashSet<>();
    private final Function<Map<String, Object>, Object> evaluation;

    private Expression(String text) {
        this.text = text;
        Matcher matcher = TOKEN.matcher(text);
        int end = 0;
        while (end < text.length()) {
            if (!matcher.find(end) || matcher.start() != end) {
                throw invalid();
            }
            tokens.add(matcher.group(1));
            end = matcher.end();
        }
        this.evaluation = argument();
        if (position < tokens.size()) {
            throw invalid();
        }
    }

    /** @throws IllegalArgumentException if the text is not a valid expression */
    public static Expression parse(String text) {
        return new Expression(text);
    }

    /** Names of the parameters it uses. */
    public Set<String> parameters() {
        return parameters;
    }

    /**
     * The result, or {@code null} if a parameter it uses has no value.
     *
     * @throws IllegalArgumentException if a value does not fit its function
     */
    public Object evaluate(Map<String, Object> values) {
        return parameters.stream().anyMatch(name -> values.get(name) == null) ? null : evaluation.apply(values);
    }

    private Function<Map<String, Object>, Object> argument() {
        String token = next();
        char first = token.charAt(0);
        if (first == '\'') {
            return values -> token.substring(1, token.length() - 1);
        }
        if (first == '-' || Character.isDigit(first)) {
            Object number = ParameterType.INTEGER.parse(token);
            return values -> number;
        }
        if ("(),".contains(token)) {
            throw invalid();
        }
        if (position == tokens.size() || !tokens.get(position).equals("(")) {
            parameters.add(token);
            return values -> values.get(token);
        }
        return call(token);
    }

    private Function<Map<String, Object>, Object> call(String name) {
        DerivedFunction function = DerivedFunction.find(name).orElseThrow(() -> new IllegalArgumentException(
                "there is no function " + name + "; use one of " + DerivedFunction.names()));
        List<Function<Map<String, Object>, Object>> arguments = new ArrayList<>();
        next(); // the opening bracket
        String separator;
        do {
            arguments.add(argument());
            separator = next();
        } while (separator.equals(","));
        if (!separator.equals(")")) {
            throw invalid();
        }
        if (arguments.size() != function.arguments()) {
            throw new IllegalArgumentException("'" + text + "' should be written as " + function.usage());
        }
        return values -> function.apply(arguments.stream().map(argument -> argument.apply(values)).toList());
    }

    private String next() {
        if (position == tokens.size()) {
            throw invalid();
        }
        return tokens.get(position++);
    }

    private IllegalArgumentException invalid() {
        return new IllegalArgumentException("'" + text + "' is not a valid expression");
    }
}
