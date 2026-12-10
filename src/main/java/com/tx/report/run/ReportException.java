package com.tx.report.run;

import java.util.List;

/** A failure with a message meant for the person running the report, and the exit code it leads to. */
public class ReportException extends RuntimeException {

    private final ExitCode exitCode;

    public ReportException(ExitCode exitCode, String message, Throwable cause) {
        super(message, cause);
        this.exitCode = exitCode;
    }

    public static ReportException invalid(String message) {
        return new ReportException(ExitCode.INVALID, message, null);
    }

    /** Every problem found, so they can all be fixed at once. */
    public static ReportException invalid(String title, List<String> problems) {
        return invalid(title + ":" + String.join("", problems.stream().map(p -> System.lineSeparator() + "  - " + p).toList()));
    }

    public ExitCode exitCode() {
        return exitCode;
    }
}
