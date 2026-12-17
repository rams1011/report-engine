package com.tx.report.parameter;

import java.util.Locale;

/** Where a parameter's value comes from. */
public enum ParameterSource {
    /** Control-M, on the command line. */
    INPUT,
    /** The report definition. */
    FIXED,
    /** This server's settings. */
    ENVIRONMENT,
    /** A query that gives one value. */
    LOOKUP,
    /** Calculated from parameters above it. */
    DERIVED,
    /** The engine, see {@link SystemValue}. */
    SYSTEM;

    /** Returns the source as written in a definition, such as {@code input}. */
    public String label() {
        return name().toLowerCase(Locale.ROOT);
    }
}
