package com.tx.report.output;

import com.tx.report.definition.ReportDefinition.Parameter;
import com.tx.report.parameter.ParameterType;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A file name with parameters: {@code {NAME}}, or {@code {NAME:format}} with a date pattern for dates, such as
 * {@code {RUN_TIMESTAMP:yyyyMMdd}}, or zeros for numbers, such as {@code {REPORT_MONTH:00}}.
 */
public final class FileNamePattern {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([^{}:]*)(?::([^{}]*))?}");
    /** Characters not allowed in a Windows file name; the slashes also keep a value from changing the folder. */
    private static final Pattern FORBIDDEN = Pattern.compile("[\\\\/:*?\"<>|\\p{Cntrl}]");

    /** The format of a date-time without a format of its own. */
    private static final String DATE_TIME_FORMAT = "yyyyMMddHHmmss";
    /** The format of a date without a format of its own. */
    private static final String DATE_FORMAT = "yyyyMMdd";
    /** A number's format: zeros only, such as {@code 00}. */
    private static final String NUMBER_FORMAT = "0+";
    /** A sample date and time to try a format on. */
    private static final LocalDateTime EXAMPLE = LocalDateTime.of(2026, 1, 2, 3, 4, 5);

    private final String pattern;

    /**
     * Creates a file name pattern.
     *
     * @param pattern the pattern, such as {@code all7_{REPORT_YEAR}{REPORT_MONTH:00}.xlsx}
     */
    public FileNamePattern(String pattern) {
        this.pattern = pattern;
    }

    /**
     * Checks the pattern against the report's parameters.
     *
     * @param parameters the report's parameters by name
     * @return each problem with the pattern; empty when there are none
     */
    public List<String> problems(Map<String, Parameter> parameters) {
        List<String> problems = new ArrayList<>();
        Matcher matcher = PLACEHOLDER.matcher(pattern);
        while (matcher.find()) {
            Parameter parameter = parameters.get(matcher.group(1));
            String format = matcher.group(2);
            if (parameter == null) {
                problems.add("{" + matcher.group(1) + "} is not a parameter");
            } else if (parameter.sensitive()) {
                problems.add(parameter.name() + " is sensitive and can't be part of a file or folder name");
            } else if (parameter.multiple()) {
                problems.add(parameter.name() + " has several values; use a derived parameter with join(" + parameter.name() + ", '-')");
            } else if (format != null && !isValid(format, parameter.type())) {
                problems.add("'" + format + "' is not a format for " + parameter.name() + " (" + parameter.type().label() + ")");
            }
        }
        String fixed = PLACEHOLDER.matcher(pattern).replaceAll("");
        if (FORBIDDEN.matcher(fixed).find() || fixed.contains("{") || fixed.contains("}")) {
            problems.add("'" + pattern + "' contains characters that are not allowed in a file or folder name");
        }
        return problems;
    }

    /**
     * Tells whether a format suits a type: zeros for numbers, a date pattern for dates.
     *
     * @param format the format
     * @param type   the parameter's type
     * @return {@code true} when the format suits the type
     */
    public static boolean isValid(String format, ParameterType type) {
        if (type.isNumber()) {
            return format.matches(NUMBER_FORMAT);
        }
        if (!type.isDate()) {
            return false;
        }
        try {
            DateTimeFormatter.ofPattern(format).format(type == ParameterType.LOCAL_DATE ? EXAMPLE.toLocalDate() : EXAMPLE);
            return true;
        } catch (RuntimeException invalid) {
            return false;
        }
    }

    /**
     * Fills the pattern with parameter values.
     *
     * @param values the parameter values by name
     * @return the file name
     * @throws IllegalArgumentException if a value is missing or has characters a file name cannot contain
     */
    public String fill(Map<String, Object> values) {
        Matcher matcher = PLACEHOLDER.matcher(pattern);
        StringBuilder name = new StringBuilder();
        while (matcher.find()) {
            Object value = values.get(matcher.group(1));
            if (value == null) {
                throw new IllegalArgumentException(matcher.group(1) + " has no value, but the file or folder name needs it");
            }
            String text = text(value, matcher.group(2));
            if (FORBIDDEN.matcher(text).find()) {
                throw new IllegalArgumentException(matcher.group(1) + " '" + text
                        + "' contains characters that are not allowed in a file or folder name");
            }
            matcher.appendReplacement(name, Matcher.quoteReplacement(text));
        }
        return matcher.appendTail(name).toString();
    }

    /** Writes a value for a file name, with its format or the default date formats. */
    private static String text(Object value, String format) {
        if (value instanceof LocalDateTime dateTime) {
            return DateTimeFormatter.ofPattern(format == null ? DATE_TIME_FORMAT : format).format(dateTime);
        }
        if (value instanceof LocalDate date) {
            return DateTimeFormatter.ofPattern(format == null ? DATE_FORMAT : format).format(date);
        }
        if (value instanceof Number && format != null) {
            return new DecimalFormat(format, DecimalFormatSymbols.getInstance(Locale.ROOT)).format(value);
        }
        return String.valueOf(value);
    }
}
