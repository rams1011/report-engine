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

    /** A report that changes nothing. */
    public static final DatabaseSettings NONE = new DatabaseSettings(null, null, null, null);

    /** The shortest timeout: a database counts in whole seconds, and 0 would mean no limit at all. */
    public static final Duration MIN_TIMEOUT = Duration.ofSeconds(1);

    /** These settings, with each one that {@code report} sets in place of this one. */
    public DatabaseSettings overriddenBy(DatabaseSettings report) {
        return new DatabaseSettings(
                first(report.connectionTimeout, connectionTimeout), first(report.queryTimeout, queryTimeout),
                first(report.checkTimeout, checkTimeout), first(report.snapshot, snapshot));
    }

    public boolean isSnapshot() {
        return Boolean.TRUE.equals(snapshot);
    }

    public int queryTimeoutSeconds() {
        return seconds(queryTimeout);
    }

    public int checkTimeoutSeconds() {
        return seconds(checkTimeout);
    }

    /**
     * The timeouts that are missing or shorter than {@link #MIN_TIMEOUT}.
     *
     * @param names how the settings are written where they come from: connection, query, check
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

    private static boolean tooShort(Duration timeout) {
        return timeout == null || timeout.compareTo(MIN_TIMEOUT) < 0;
    }

    private static int seconds(Duration timeout) {
        return Math.toIntExact(timeout.toSeconds());
    }

    private static <T> T first(T own, T fallback) {
        return own == null ? fallback : own;
    }
}
