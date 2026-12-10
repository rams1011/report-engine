package com.tx.report.parameter;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAccessor;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/** The functions a {@code derived} parameter can use. Definitions cannot contain code of their own. */
enum DerivedFunction {
    YEAR_START("yearStart(year)", a -> LocalDate.of(integer(a, 0), 1, 1)),
    YEAR_END("yearEnd(year)", a -> LocalDate.of(integer(a, 0), 12, 31)),
    QUARTER_START("quarterStart(year, quarter)", a -> firstMonthOfQuarter(a).atDay(1)),
    QUARTER_END("quarterEnd(year, quarter)", a -> firstMonthOfQuarter(a).plusMonths(2).atEndOfMonth()),
    MONTH_START("monthStart(year, month)", a -> YearMonth.of(integer(a, 0), integer(a, 1)).atDay(1)),
    MONTH_END("monthEnd(year, month)", a -> YearMonth.of(integer(a, 0), integer(a, 1)).atEndOfMonth()),
    FORMAT("format(date, 'pattern')", DerivedFunction::format),
    JOIN("join(list, 'separator')", DerivedFunction::join);

    private final String usage;
    private final Function<List<Object>, Object> body;

    /** @param usage how it is written; its name and number of arguments are taken from this */
    DerivedFunction(String usage, Function<List<Object>, Object> body) {
        this.usage = usage;
        this.body = body;
    }

    static Optional<DerivedFunction> find(String name) {
        return Arrays.stream(values()).filter(function -> function.label().equals(name)).findFirst();
    }

    static String names() {
        return String.join(", ", Arrays.stream(values()).map(DerivedFunction::label).toList());
    }

    private String label() {
        return usage.substring(0, usage.indexOf('('));
    }

    String usage() {
        return usage;
    }

    int arguments() {
        return usage.split(",").length;
    }

    /** @throws IllegalArgumentException if a value does not fit, such as month 13 */
    Object apply(List<Object> values) {
        try {
            return body.apply(values);
        } catch (DateTimeException | IllegalArgumentException invalid) {
            throw new IllegalArgumentException(usage + ": " + invalid.getMessage(), invalid);
        }
    }

    private static YearMonth firstMonthOfQuarter(List<Object> values) {
        int quarter = integer(values, 1);
        if (quarter < 1 || quarter > 4) {
            throw new IllegalArgumentException("quarter must be 1 to 4, not " + quarter);
        }
        return YearMonth.of(integer(values, 0), quarter * 3 - 2);
    }

    private static int integer(List<Object> values, int index) {
        if (values.get(index) instanceof Integer number) {
            return number;
        }
        throw new IllegalArgumentException("'" + values.get(index) + "' must be an Integer");
    }

    private static String join(List<Object> values) {
        if (values.get(0) instanceof List<?> list && values.get(1) instanceof String separator) {
            return String.join(separator, list.stream().map(String::valueOf).toList());
        }
        throw new IllegalArgumentException("needs a parameter with several values and a separator in quotes");
    }

    private static String format(List<Object> values) {
        if (values.get(0) instanceof TemporalAccessor date && values.get(1) instanceof String pattern) {
            return DateTimeFormatter.ofPattern(pattern).format(date);
        }
        throw new IllegalArgumentException("needs a date and a pattern in quotes");
    }
}
