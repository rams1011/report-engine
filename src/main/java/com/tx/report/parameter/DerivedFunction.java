package com.tx.report.parameter;

import java.time.DateTimeException;
import java.time.Month;
import java.time.Year;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAccessor;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/** The functions a {@code derived} parameter can use. Definitions cannot contain code of their own. */
enum DerivedFunction {
    YEAR_START("yearStart(year)", a -> Year.of(integer(a, 0)).atDay(1)),
    YEAR_END("yearEnd(year)", a -> Year.of(integer(a, 0)).atMonth(Month.DECEMBER).atEndOfMonth()),
    QUARTER_START("quarterStart(year, quarter)", a -> firstMonthOfQuarter(a).atDay(1)),
    QUARTER_END("quarterEnd(year, quarter)", a -> lastMonthOfQuarter(a).atEndOfMonth()),
    MONTH_START("monthStart(year, month)", a -> YearMonth.of(integer(a, 0), integer(a, 1)).atDay(1)),
    MONTH_END("monthEnd(year, month)", a -> YearMonth.of(integer(a, 0), integer(a, 1)).atEndOfMonth()),
    FORMAT("format(date, 'pattern')", DerivedFunction::format),
    JOIN("join(list, 'separator')", DerivedFunction::join);

    private static final int QUARTERS = 4;
    private static final int MONTHS_PER_QUARTER = 3;

    private final String usage;
    private final Function<List<Object>, Object> body;

    /**
     * Defines a function.
     *
     * @param usage how it is written, from which its name and number of arguments are taken
     * @param body  what it calculates from its arguments
     */
    DerivedFunction(String usage, Function<List<Object>, Object> body) {
        this.usage = usage;
        this.body = body;
    }

    /** Finds a function by the name used in expressions, such as {@code monthEnd}. */
    static Optional<DerivedFunction> find(String name) {
        return Arrays.stream(values()).filter(function -> function.label().equals(name)).findFirst();
    }

    /** Returns the names of all functions, for messages. */
    static String names() {
        return String.join(", ", Arrays.stream(values()).map(DerivedFunction::label).toList());
    }

    /** Returns the name used in expressions. */
    private String label() {
        return usage.substring(0, usage.indexOf('('));
    }

    /** Returns how the function is written, such as {@code monthEnd(year, month)}. */
    String usage() {
        return usage;
    }

    /** Returns the number of arguments. */
    int arguments() {
        return usage.split(",").length;
    }

    /**
     * Calculates the function's value.
     *
     * @param values the arguments
     * @return the value
     * @throws IllegalArgumentException if a value does not fit, such as month 13
     */
    Object apply(List<Object> values) {
        try {
            return body.apply(values);
        } catch (DateTimeException | IllegalArgumentException invalid) {
            throw new IllegalArgumentException(usage + ": " + invalid.getMessage(), invalid);
        }
    }

    /** Returns the first month of the quarter given by a year and a quarter argument. */
    private static YearMonth firstMonthOfQuarter(List<Object> values) {
        int quarter = integer(values, 1);
        if (quarter < 1 || quarter > QUARTERS) {
            throw new IllegalArgumentException("quarter must be 1 to " + QUARTERS + ", not " + quarter);
        }
        return YearMonth.of(integer(values, 0), (quarter - 1) * MONTHS_PER_QUARTER + 1);
    }

    /** Returns the last month of the quarter given by a year and a quarter argument. */
    private static YearMonth lastMonthOfQuarter(List<Object> values) {
        return firstMonthOfQuarter(values).plusMonths(MONTHS_PER_QUARTER - 1);
    }

    /** Returns an argument that must be an Integer. */
    private static int integer(List<Object> values, int index) {
        if (values.get(index) instanceof Integer number) {
            return number;
        }
        throw new IllegalArgumentException("'" + values.get(index) + "' must be an Integer");
    }

    /** Joins a list's values with a separator. */
    private static String join(List<Object> values) {
        if (values.get(0) instanceof List<?> list && values.get(1) instanceof String separator) {
            return String.join(separator, list.stream().map(String::valueOf).toList());
        }
        throw new IllegalArgumentException("needs a parameter with several values and a separator in quotes");
    }

    /** Formats a date with a pattern. */
    private static String format(List<Object> values) {
        if (values.get(0) instanceof TemporalAccessor date && values.get(1) instanceof String pattern) {
            return DateTimeFormatter.ofPattern(pattern).format(date);
        }
        throw new IllegalArgumentException("needs a date and a pattern in quotes");
    }
}
