package com.tx.report.parameter;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.function.Function;

/** The basic Java types a parameter can have. */
public enum ParameterType {
    STRING(String.class, "text", text -> text),
    INTEGER(Integer.class, "a whole number", Integer::valueOf),
    LONG(Long.class, "a whole number", Long::valueOf),
    BIG_DECIMAL(BigDecimal.class, "a number such as 12.5", BigDecimal::new),
    BOOLEAN(Boolean.class, "true or false", ParameterType::parseBoolean),
    LOCAL_DATE(LocalDate.class, "a date such as 2026-10-31 or 20261031", ParameterType::parseDate),
    LOCAL_DATE_TIME(LocalDateTime.class, "a date and time such as 2026-10-31T14:30:00", LocalDateTime::parse);

    /** The sample date: the first day of a month and a year, which every function accepts. */
    private static final LocalDate SAMPLE_DATE = LocalDate.of(2026, 1, 1);
    private static final String SAMPLE_TEXT = "-";
    /** Tells ISO dates such as 2026-10-31 from basic ones such as 20261031. */
    private static final String DATE_SEPARATOR = "-";

    private final Class<?> javaType;
    private final String description;
    private final Function<String, Object> parser;

    /**
     * Defines a type.
     *
     * @param javaType    the Java class of its values
     * @param description what a value looks like, for messages
     * @param parser      converts text to a value
     */
    ParameterType(Class<?> javaType, String description, Function<String, Object> parser) {
        this.javaType = javaType;
        this.description = description;
        this.parser = parser;
    }

    /** Returns the type as written in a definition: the Java class name, such as {@code LocalDate}. */
    public String label() {
        return javaType.getSimpleName();
    }

    /** Tells whether the type is a number. */
    public boolean isNumber() {
        return Number.class.isAssignableFrom(javaType);
    }

    /** Tells whether the type is a date or a date-time. */
    public boolean isDate() {
        return this == LOCAL_DATE || this == LOCAL_DATE_TIME;
    }

    /** Tells whether a value has this type. */
    public boolean accepts(Object value) {
        return javaType.isInstance(value);
    }

    /** Returns a value of this type that works in every derived function, for checking a definition. */
    public Object sample() {
        return switch (this) {
            case STRING -> SAMPLE_TEXT;
            case INTEGER -> 1;
            case LONG -> 1L;
            case BIG_DECIMAL -> BigDecimal.ONE;
            case BOOLEAN -> true;
            case LOCAL_DATE -> SAMPLE_DATE;
            case LOCAL_DATE_TIME -> SAMPLE_DATE.atStartOfDay();
        };
    }

    /**
     * Converts a value from a database to this type without changing it: 12.5 is not an Integer, and a date with a
     * time other than midnight is not a LocalDate.
     *
     * @param value the database value
     * @return the value as this type
     * @throws IllegalArgumentException if it does not fit
     */
    Object convert(Object value) {
        Object plain = value instanceof Timestamp timestamp ? timestamp.toLocalDateTime()
                : value instanceof Date date ? date.toLocalDate() : value;
        if (accepts(plain)) {
            return plain;
        }
        try {
            if (plain instanceof LocalDateTime dateTime && this == LOCAL_DATE && dateTime.toLocalTime().equals(LocalTime.MIDNIGHT)) {
                return dateTime.toLocalDate();
            }
            if (plain instanceof LocalDate date && this == LOCAL_DATE_TIME) {
                return date.atStartOfDay();
            }
            if (plain instanceof Number number && (isNumber() || this == STRING)) {
                BigDecimal exact = new BigDecimal(number.toString());
                return switch (this) {
                    case INTEGER -> exact.intValueExact();
                    case LONG -> exact.longValueExact();
                    case BIG_DECIMAL -> exact;
                    default -> exact.toPlainString();
                };
            }
        } catch (ArithmeticException tooPrecise) {
            throw new IllegalArgumentException("'" + plain + "' is not " + description, tooPrecise);
        }
        if (plain instanceof String text) {
            return parse(text.trim());
        }
        throw new IllegalArgumentException("'" + plain + "' is not " + description);
    }

    /**
     * Converts text to this type.
     *
     * @param text the text
     * @return the value
     * @throws IllegalArgumentException with a message that says what is expected
     */
    public Object parse(String text) {
        try {
            return parser.apply(text);
        } catch (RuntimeException invalid) {
            throw new IllegalArgumentException("'" + text + "' is not " + description, invalid);
        }
    }

    /** Reads {@code true} or {@code false}, ignoring case. */
    private static Boolean parseBoolean(String text) {
        if (text.equalsIgnoreCase(Boolean.TRUE.toString()) || text.equalsIgnoreCase(Boolean.FALSE.toString())) {
            return Boolean.valueOf(text);
        }
        throw new IllegalArgumentException(text);
    }

    /** Reads a date such as 2026-10-31 or 20261031. */
    private static LocalDate parseDate(String text) {
        return LocalDate.parse(text, text.contains(DATE_SEPARATOR) ? DateTimeFormatter.ISO_LOCAL_DATE : DateTimeFormatter.BASIC_ISO_DATE);
    }
}
