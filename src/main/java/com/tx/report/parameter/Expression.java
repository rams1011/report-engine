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

    /** Splits the text into tokens and parses it. */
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

    /**
     * Parses an expression.
     *
     * @param text the expression, such as {@code monthEnd(REPORT_YEAR, REPORT_MONTH)}
     * @return the parsed expression
     * @throws IllegalArgumentException if the text is not a valid expression
     */
    public static Expression parse(String text) {
        return new Expression(text);
    }

    /** Returns the names of the parameters the expression uses, in order. */
    public Set<String> parameters() {
        return parameters;
    }

    /**
     * Calculates the expression.
     *
     * @param values the parameter values by name
     * @return the result, or {@code null} when a parameter it uses has no value
     * @throws IllegalArgumentException if a value does not fit its function
     */
    public Object evaluate(Map<String, Object> values) {
        return parameters.stream().anyMatch(name -> values.get(name) == null) ? null : evaluation.apply(values);
    }

    /** Parses the next argument: text, a whole number, a parameter name or a function call. */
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

    /** Parses a function call's arguments and checks their number. */
    private Function<Map<String, Object>, Object> call(String name) {
        DerivedFunction function = DerivedFunction.find(name).orElseThrow(() -> new IllegalArgumentException(
                "there is no function " + name + "; use one of " + DerivedFunction.names()));
        List<Function<Map<String, Object>, Object>> arguments = new ArrayList<>();
        next(); // Skip the opening bracket.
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

    /** Returns the next token; fails when there is none. */
    private String next() {
        if (position == tokens.size()) {
            throw invalid();
        }
        return tokens.get(position++);
    }

    /** Returns the error for an expression that cannot be read. */
    private IllegalArgumentException invalid() {
        return new IllegalArgumentException("'" + text + "' is not a valid expression");
    }
}
