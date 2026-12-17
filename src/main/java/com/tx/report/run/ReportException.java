package com.tx.report.run;

import java.util.List;

/** A failure with a message meant for the person running the report, and the exit code it leads to. */
public class ReportException extends RuntimeException {

    private final ExitCode exitCode;

    /**
     * Creates a failure.
     *
     * @param exitCode the exit code the run ends with
     * @param message  what went wrong, for the person running the report
     * @param cause    the underlying failure; may be {@code null}
     */
    public ReportException(ExitCode exitCode, String message, Throwable cause) {
        super(message, cause);
        this.exitCode = exitCode;
    }

    /**
     * Creates a failure with exit code 3: the parameters, definition or settings are wrong.
     *
     * @param message what is wrong
     * @return the exception
     */
    public static ReportException invalid(String message) {
        return new ReportException(ExitCode.INVALID, message, null);
    }

    /**
     * Creates a failure with exit code 3 that lists every problem found, so they can all be fixed at once.
     *
     * @param title    what was checked
     * @param problems each problem, one per line
     * @return the exception
     */
    public static ReportException invalid(String title, List<String> problems) {
        return invalid(title + ":" + String.join("", problems.stream().map(p -> System.lineSeparator() + "  - " + p).toList()));
    }

    /** Returns the exit code the run ends with. */
    public ExitCode exitCode() {
        return exitCode;
    }
}
