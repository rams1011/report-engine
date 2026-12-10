package com.tx.report.run;

import org.slf4j.MDC;

import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Locale;
import java.util.function.Supplier;

/**
 * The IDs on every log line, by which a run is found in Elastic. {@code report.id} names the report,
 * {@code trace.id} one run of it, and {@code span.id} one step of the run ({@code report.step} says which).
 * Trace and span IDs have the W3C Trace Context format, so a tracing library can take over later.
 */
public final class RunLog {

    static final String REPORT_ID = "report.id";
    static final String TRACE_ID = "trace.id";
    static final String SPAN_ID = "span.id";
    static final String STEP = "report.step";
    static final String ORDER_ID = "controlm.order_id";

    private static final SecureRandom RANDOM = new SecureRandom();

    private RunLog() {
    }

    /** Starts a run's IDs on this thread and returns its trace ID. Called before Spring starts. */
    public static String start(String reportId, String controlMOrderId) {
        clear();
        String traceId = randomHex(16);
        MDC.put(TRACE_ID, traceId);
        MDC.put(SPAN_ID, randomHex(8));
        MDC.put(STEP, "run");
        if (reportId != null) {
            MDC.put(REPORT_ID, reportId);
        }
        if (controlMOrderId != null) {
            MDC.put(ORDER_ID, controlMOrderId);
        }
        return traceId;
    }

    public static void clear() {
        for (String key : new String[] {REPORT_ID, TRACE_ID, SPAN_ID, STEP, ORDER_ID}) {
            MDC.remove(key);
        }
    }

    /**
     * Runs one step under its own span ID. When the step fails, its IDs stay in place, so that the error
     * logged by the caller carries the ID of the step that failed.
     */
    public static <T> T step(String name, Supplier<T> work) {
        String outerSpan = MDC.get(SPAN_ID);
        String outerStep = MDC.get(STEP);
        MDC.put(SPAN_ID, randomHex(8));
        MDC.put(STEP, name);
        T result = work.get();
        MDC.put(SPAN_ID, outerSpan);
        MDC.put(STEP, outerStep);
        return result;
    }

    /** Runs work that concerns one of several reports under that report's ID and its own span ID. */
    static <T> T forReport(String reportId, Supplier<T> work) {
        String outer = MDC.get(REPORT_ID);
        MDC.put(REPORT_ID, reportId);
        try {
            return step("check", work);
        } finally {
            if (outer == null) {
                MDC.remove(REPORT_ID);
            } else {
                MDC.put(REPORT_ID, outer);
            }
        }
    }

    /** The time since {@code startedNanos}, for messages. */
    public static String seconds(long startedNanos) {
        return String.format(Locale.ROOT, "%.1f", (System.nanoTime() - startedNanos) / 1e9);
    }

    private static String randomHex(int bytes) {
        byte[] id = new byte[bytes];
        RANDOM.nextBytes(id);
        id[0] |= 1; // an ID of only zeros is not allowed
        return HexFormat.of().formatHex(id);
    }
}
