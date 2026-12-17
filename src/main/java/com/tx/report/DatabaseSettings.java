package com.tx.report;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * How the engine uses a database. The environment's {@code report.database} settings are the defaults; a report's own
 * {@code database:} block changes any of them for that report. A setting that is not set is {@code null}.
 *
 * @param connectionTimeout the longest wait for a connection before a run fails as temporary, such as {@code 15s}
 * @param queryTimeout      the longest time one query may take, such as {@code 300s}
 * @param checkTimeout      the longest wait for a database to answer the configuration check, such as {@code 10s}
 * @param snapshot          whether all queries on one data source see the data of the same point in time
 */
public record DatabaseSettings(Duration connectionTimeout, Duration queryTimeout, Duration checkTimeout, Boolean snapshot) {

    /** Settings that change nothing, for a report without a {@code database:} block. */
    public static final DatabaseSettings NONE = new DatabaseSettings(null, null, null, null);

    /** The shortest timeout: databases count whole seconds, and 0 would mean no limit. */
    public static final Duration MIN_TIMEOUT = Duration.ofSeconds(1);

    /**
     * Combines these settings with a report's own.
     *
     * @param report the report's settings
     * @return these settings, with each one the report sets in its place
     */
    public DatabaseSettings overriddenBy(DatabaseSettings report) {
        return new DatabaseSettings(
                first(report.connectionTimeout, connectionTimeout), first(report.queryTimeout, queryTimeout),
                first(report.checkTimeout, checkTimeout), first(report.snapshot, snapshot));
    }

    /** Tells whether the report's queries share a snapshot of the data. */
    public boolean isSnapshot() {
        return Boolean.TRUE.equals(snapshot);
    }

    /** Returns the query timeout in whole seconds. */
    public int queryTimeoutSeconds() {
        return seconds(queryTimeout);
    }

    /** Returns the configuration check's timeout in whole seconds. */
    public int checkTimeoutSeconds() {
        return seconds(checkTimeout);
    }

    /**
     * Finds the timeouts that are missing or shorter than {@link #MIN_TIMEOUT}.
     *
     * @param connectionName how the connection timeout is written where it comes from
     * @param queryName      how the query timeout is written where it comes from
     * @param checkName      how the check timeout is written where it comes from
     * @return the names of the timeouts that are too short
     */
    public List<String> tooShort(String connectionName, String queryName, String checkName) {
        List<String> names = new ArrayList<>();
        if (tooShort(connectionTimeout)) {
            names.add(connectionName);
        }
        if (tooShort(queryTimeout)) {
            names.add(queryName);
        }
        if (tooShort(checkTimeout)) {
            names.add(checkName);
        }
        return names;
    }

    /** Tells whether a timeout is missing or shorter than {@link #MIN_TIMEOUT}. */
    private static boolean tooShort(Duration timeout) {
        return timeout == null || timeout.compareTo(MIN_TIMEOUT) < 0;
    }

    /** Returns a timeout in whole seconds. */
    private static int seconds(Duration timeout) {
        return Math.toIntExact(timeout.toSeconds());
    }

    /** Returns the report's own setting, or the fallback when the report does not set it. */
    private static <T> T first(T own, T fallback) {
        return own == null ? fallback : own;
    }
}
