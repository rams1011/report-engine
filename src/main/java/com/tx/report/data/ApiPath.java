package com.tx.report.data;

import com.tx.report.definition.ReportDefinition.Parameter;
import com.tx.report.output.FileNamePattern;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The path of an API call, added to the API's address: {@code /v1/policies?year={REPORT_YEAR}&month={REPORT_MONTH:00}}.
 * Values are URL-encoded, so a value can't change the path's form. A date is written as {@code 2026-10-31} and a date
 * and time as {@code 2026-10-31T14:30:00} unless the placeholder has a format; several values are joined with commas.
 */
public final class ApiPath {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([^{}:]*)(?::([^{}]*))?}");
    /** What may not be in the path's own text: another address, a fragment, spaces, or a stray brace. */
    private static final Pattern FORBIDDEN = Pattern.compile("://|[#{}\\s\\\\]|\\p{Cntrl}");
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final String HIDDEN = "*****";

    private final String path;

    public ApiPath(String path) {
        this.path = path;
    }

    /** The path with its values, and as it may be logged: with the values of sensitive parameters hidden. */
    public record Filled(String path, String logged) {
    }

    /** The parameters the path uses, in their order. */
    public List<String> names() {
        List<String> names = new ArrayList<>();
        Matcher matcher = PLACEHOLDER.matcher(path);
        while (matcher.find()) {
            if (!names.contains(matcher.group(1))) {
                names.add(matcher.group(1));
            }
        }
        return names;
    }

    /** What is wrong with the path, given the report's parameters. */
    public List<String> problems(Map<String, Parameter> parameters) {
        List<String> problems = new ArrayList<>();
        if (!path.startsWith("/") || path.startsWith("//")) {
            problems.add("'" + path + "' must start with one /, such as /v1/policies; the address is in the API's settings");
        }
        Matcher matcher = PLACEHOLDER.matcher(path);
        while (matcher.find()) {
            Parameter parameter = parameters.get(matcher.group(1));
            String format = matcher.group(2);
            if (parameter == null) {
                problems.add("{" + matcher.group(1) + "} is not a parameter");
            } else if (format != null && !FileNamePattern.isValid(format, parameter.type())) {
                problems.add("'" + format + "' is not a format for " + parameter.name() + " (" + parameter.type().label() + ")");
            }
        }
        if (FORBIDDEN.matcher(PLACEHOLDER.matcher(path).replaceAll("")).find()) {
            problems.add("'" + path + "' may not contain ://, #, \\, braces or spaces outside {NAME}");
        }
        return problems;
    }

    /**
     * @param sensitive whether a parameter's value must not be logged
     * @throws IllegalArgumentException if a value is missing
     */
    public Filled fill(Map<String, Object> values, Predicate<String> sensitive) {
        Matcher matcher = PLACEHOLDER.matcher(path);
        StringBuilder filled = new StringBuilder();
        while (matcher.find()) {
            String name = matcher.group(1);
            Object value = values.get(name);
            if (value == null) {
                throw new IllegalArgumentException(name + " has no value, but the path of the API call needs it");
            }
            String encoded = encode(text(value, matcher.group(2)));
            matcher.appendReplacement(filled, Matcher.quoteReplacement(encoded));
        }
        matcher.appendTail(filled);
        return new Filled(filled.toString(), logged(values, sensitive));
    }

    /** The path again, with sensitive values hidden. */
    private String logged(Map<String, Object> values, Predicate<String> sensitive) {
        Matcher matcher = PLACEHOLDER.matcher(path);
        StringBuilder logged = new StringBuilder();
        while (matcher.find()) {
            String name = matcher.group(1);
            String shown = sensitive.test(name) ? HIDDEN : encode(text(values.get(name), matcher.group(2)));
            matcher.appendReplacement(logged, Matcher.quoteReplacement(shown));
        }
        return matcher.appendTail(logged).toString();
    }

    private static String text(Object value, String format) {
        if (value instanceof Collection<?> several) {
            return several.stream().map(each -> text(each, format)).collect(Collectors.joining(","));
        }
        if (value instanceof LocalDateTime dateTime) {
            return (format == null ? DATE_TIME : DateTimeFormatter.ofPattern(format)).format(dateTime);
        }
        if (value instanceof LocalDate date) {
            return (format == null ? DateTimeFormatter.ISO_LOCAL_DATE : DateTimeFormatter.ofPattern(format)).format(date);
        }
        if (value instanceof Number number && format != null) {
            return new DecimalFormat(format, DecimalFormatSymbols.getInstance(Locale.ROOT)).format(number);
        }
        if (value instanceof BigDecimal decimal) {
            return decimal.toPlainString();
        }
        return String.valueOf(value);
    }

    /** Percent-encodes all but letters, digits and {@code - . _ ~}, which is right in a path and in a query. */
    static String encode(String text) {
        StringBuilder encoded = new StringBuilder();
        for (byte b : text.getBytes(StandardCharsets.UTF_8)) {
            char c = (char) (b & 0xFF);
            if (c < 128 && (Character.isLetterOrDigit(c) || "-._~".indexOf(c) >= 0)) {
                encoded.append(c);
            } else {
                encoded.append('%').append(String.format("%02X", b & 0xFF));
            }
        }
        return encoded.toString();
    }
}
