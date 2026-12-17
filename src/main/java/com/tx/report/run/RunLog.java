package com.tx.report.run;

import org.slf4j.MDC;

import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Locale;
import java.util.function.Supplier;

/**
 * Puts the IDs that find a run in Elastic on every log line: {@code report.id} for the report, {@code trace.id} for
 * one run and {@code span.id} for one step of it. The IDs use the W3C Trace Context format.
 */
public final class RunLog {

    static final String REPORT_ID = "report.id";
    static final String TRACE_ID = "trace.id";
    static final String SPAN_ID = "span.id";
    static final String STEP = "report.step";
    static final String ORDER_ID = "controlm.order_id";

    /** W3C Trace Context: 16 bytes for a trace ID, 8 for a span ID. */
    private static final int TRACE_ID_BYTES = 16;
    private static final int SPAN_ID_BYTES = 8;
    private static final String RUN_STEP = "run";
    private static final String CHECK_STEP = "check";
    private static final double NANOS_PER_SECOND = 1e9;
    private static final SecureRandom RANDOM = new SecureRandom();

    private RunLog() {
    }

    /**
     * Starts a run's IDs on this thread. It is called before Spring starts.
     *
     * @param reportId        the report, or {@code null} when checking every report
     * @param controlMOrderId Control-M's order ID, or {@code null}
     * @return the run's trace ID
     */
    public static String start(String reportId, String controlMOrderId) {
        clear();
        String traceId = randomHex(TRACE_ID_BYTES);
        MDC.put(TRACE_ID, traceId);
        MDC.put(SPAN_ID, randomHex(SPAN_ID_BYTES));
        MDC.put(STEP, RUN_STEP);
        if (reportId != null) {
            MDC.put(REPORT_ID, reportId);
        }
        if (controlMOrderId != null) {
            MDC.put(ORDER_ID, controlMOrderId);
        }
        return traceId;
    }

    /** Removes the run's IDs from this thread. */
    public static void clear() {
        for (String key : new String[] {REPORT_ID, TRACE_ID, SPAN_ID, STEP, ORDER_ID}) {
            MDC.remove(key);
        }
    }

    /**
     * Runs one step under its own span ID. When the step fails its IDs stay in place, so the error the caller logs
     * carries the ID of the step that failed.
     *
     * @param name the step's name, such as {@code data}
     * @param work the step
     * @param <T>  the step's result type
     * @return the step's result
     */
    public static <T> T step(String name, Supplier<T> work) {
        String outerSpan = MDC.get(SPAN_ID);
        String outerStep = MDC.get(STEP);
        MDC.put(SPAN_ID, randomHex(SPAN_ID_BYTES));
        MDC.put(STEP, name);
        T result = work.get();
        MDC.put(SPAN_ID, outerSpan);
        MDC.put(STEP, outerStep);
        return result;
    }

    /** Runs work for one of several reports under that report's ID and its own span ID. */
    static <T> T forReport(String reportId, Supplier<T> work) {
        String outer = MDC.get(REPORT_ID);
        MDC.put(REPORT_ID, reportId);
        try {
            return step(CHECK_STEP, work);
        } finally {
            if (outer == null) {
                MDC.remove(REPORT_ID);
            } else {
                MDC.put(REPORT_ID, outer);
            }
        }
    }

    /**
     * Returns the seconds since a start time, for messages.
     *
     * @param startedNanos the start, from {@link System#nanoTime()}
     * @return the seconds with one decimal, such as {@code 2.4}
     */
    public static String seconds(long startedNanos) {
        return String.format(Locale.ROOT, "%.1f", (System.nanoTime() - startedNanos) / NANOS_PER_SECOND);
    }

    /** Returns a random ID of the given number of bytes as hex. */
    private static String randomHex(int bytes) {
        byte[] id = new byte[bytes];
        RANDOM.nextBytes(id);
        id[0] |= 1; // An ID of only zeros is not allowed.
        return HexFormat.of().formatHex(id);
    }
}
