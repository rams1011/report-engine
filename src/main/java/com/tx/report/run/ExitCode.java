package com.tx.report.run;

/** The exit codes the process returns to Control-M, the same for every report. */
public enum ExitCode {
    /** The report was produced. */
    SUCCESS(0),
    /** A temporary problem such as a lost connection: running the job again may work. */
    TEMPORARY_FAILURE(1),
    /** The report could not be produced. */
    REPORT_FAILURE(2),
    /** Wrong parameters, report definition or settings: running the job again will not help. */
    INVALID(3);

    private final int code;

    /** Defines an exit code by its number. */
    ExitCode(int code) {
        this.code = code;
    }

    /** Returns the number the process exits with. */
    public int code() {
        return code;
    }
}
