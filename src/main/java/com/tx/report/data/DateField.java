package com.tx.report.data;

import com.tx.template.data.TemplateDates;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.ResolverStyle;
import java.time.temporal.ChronoField;
import java.time.temporal.TemporalAccessor;
import java.time.temporal.TemporalQueries;
import java.util.Locale;
import java.util.Optional;

/**
 * A field of an API's rows whose text is a date: {@code EFFECTIVE_DATE} for ISO text such as {@code 2026-10-31}, or
 * {@code PAID_ON:dd/MM/yyyy} with the pattern the API uses.
 *
 * @param name    the field's name
 * @param pattern the Java pattern of its text, or {@code null} for ISO text
 */
public record DateField(String name, String pattern) {

    /** A sample to try a pattern on: a date, a time with seconds and an afternoon hour, and a zone. */
    private static final ZonedDateTime SAMPLE = ZonedDateTime.of(2026, 1, 2, 15, 4, 5, 0, ZoneId.of("America/Chicago"));

    /**
     * Reads an entry of {@code dates}: a name, or a name, a colon and a pattern.
     *
     * @param entry such as {@code EFFECTIVE_DATE} or {@code PAID_ON:dd/MM/yyyy}
     * @return the field
     */
    public static DateField of(String entry) {
        int colon = entry.indexOf(':');
        return colon < 0 ? new DateField(entry.strip(), null)
                : new DateField(entry.substring(0, colon).strip(), entry.substring(colon + 1).strip());
    }

    /**
     * Checks the pattern: it must read back what it writes, as a whole date, time, or date and time.
     *
     * @return what is wrong with it, if anything
     */
    public Optional<String> problem() {
        if (pattern == null) {
            return Optional.empty();
        }
        String wanted = "; use a Java pattern such as dd/MM/yyyy or dd/MM/yyyy HH:mm";
        if (pattern.isEmpty()) {
            return Optional.of("the pattern after " + name + ": is missing" + wanted);
        }
        DateTimeFormatter formatter;
        String sample;
        try {
            formatter = formatter();
            sample = formatter.format(SAMPLE);
        } catch (RuntimeException invalid) {
            return Optional.of("'" + pattern + "' is not a date pattern: " + invalid.getMessage() + wanted);
        }
        // A pattern with date letters can't write a time alone, and one with time letters can't write a date alone.
        boolean hasDate = !canWrite(formatter, LocalTime.MIDNIGHT);
        boolean hasTime = !canWrite(formatter, LocalDate.EPOCH);
        Object read;
        try {
            read = read(formatter.parse(sample));
        } catch (DateTimeException incomplete) {
            read = null;
        }
        if (read == null || hasDate != (TemplateDates.kind(read) != TemplateDates.Kind.TIME)
                || hasTime != (TemplateDates.kind(read) != TemplateDates.Kind.DATE)) {
            return Optional.of("'" + pattern + "' doesn't give a whole date, time, or date and time; it needs a day, a month"
                    + " and a year, and hh needs a for AM/PM (or use HH)");
        }
        return Optional.empty();
    }

    /**
     * Reads a value of the field.
     *
     * @param text the field's text
     * @return a {@code LocalDate}, {@code LocalDateTime}, {@code LocalTime} or, with a zone or offset,
     * {@code ZonedDateTime}; {@code null} when the text doesn't match
     */
    Object read(String text) {
        if (pattern == null) {
            return TemplateDates.parse(text);
        }
        try {
            return read(formatter().parse(text.strip()));
        } catch (DateTimeException | IllegalArgumentException mismatch) {
            return null;
        }
    }

    /** Describes what the field's text must look like, for messages. */
    String expected() {
        return pattern == null ? "a date such as 2026-10-31 or 2026-10-31T14:30:00" : "a date in the pattern " + pattern;
    }

    /** Returns how the field was written in {@code dates}. */
    @Override
    public String toString() {
        return pattern == null ? name : name + ":" + pattern;
    }

    /**
     * Builds the parser: strict, so 31/02/2026 is refused rather than moved to another day, with month names in English
     * and {@code yyyy} meaning the current era.
     */
    private DateTimeFormatter formatter() {
        return new DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(pattern)
                .parseDefaulting(ChronoField.ERA, 1)
                .toFormatter(Locale.ENGLISH)
                .withResolverStyle(ResolverStyle.STRICT);
    }

    /** Tells whether a formatter can write a value, which it can't when the value lacks a field it writes. */
    private static boolean canWrite(DateTimeFormatter formatter, TemporalAccessor value) {
        try {
            formatter.format(value);
            return true;
        } catch (DateTimeException missing) {
            return false;
        }
    }

    /** Turns parsed fields into the most complete value they make. */
    private static Object read(TemporalAccessor parsed) {
        LocalDate date = parsed.query(TemporalQueries.localDate());
        LocalTime time = parsed.query(TemporalQueries.localTime());
        ZoneId zone = parsed.query(TemporalQueries.zone());
        if (date != null && time != null) {
            return zone == null ? LocalDateTime.of(date, time) : ZonedDateTime.of(date, time, zone);
        }
        if (date != null) {
            return date;
        }
        if (time != null) {
            return time;
        }
        throw new DateTimeException("no whole date or time");
    }
}
