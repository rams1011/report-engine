package com.tx.report.run;

/** What the process returns to Control-M. The same for every report. */
public enum ExitCode {
    SUCCESS(0),
    /** A temporary problem such as a lost connection: running the job again may work. */
    TEMPORARY_FAILURE(1),
    /** The report could not be produced. */
    REPORT_FAILURE(2),
    /** Wrong parameters, report definition or settings: running the job again will not help. */
    INVALID(3);

    private final int code;

    ExitCode(int code) {
        this.code = code;
    }

    public int code() {
        return code;
    }
}
