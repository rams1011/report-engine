package com.tx.report.parameter;

import java.util.Arrays;
import java.util.Optional;

/** Values the engine supplies; a {@code system} parameter has one of these names. */
public enum SystemValue {
    /** When the run started, to the second, in the server's time zone. */
    RUN_TIMESTAMP(ParameterType.LOCAL_DATE_TIME);

    private final ParameterType type;

    /** Defines a system value by its type. */
    SystemValue(ParameterType type) {
        this.type = type;
    }

    /** Returns the value's type. */
    public ParameterType type() {
        return type;
    }

    /**
     * Finds a system value by name.
     *
     * @param name the name, such as {@code RUN_TIMESTAMP}
     * @return the value, or empty when there is none with that name
     */
    public static Optional<SystemValue> find(String name) {
        return Arrays.stream(values()).filter(value -> value.name().equals(name)).findFirst();
    }

    /** Returns the names of all system values, for messages. */
    public static String names() {
        return String.join(", ", Arrays.stream(values()).map(Enum::name).toList());
    }
}
