package com.tx.report.run;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static com.tx.report.Text.blankToNull;

/**
 * The {@code --NAME=value} arguments from Control-M. The names in {@link #RESERVED} are for the engine; the others
 * are the report's input parameters.
 *
 * @param reportId        the report to run or check, or {@code null} to check every report
 * @param controlMOrderId Control-M's order ID, for the log; may be {@code null}
 * @param environment     the environment this job is for, or {@code null} to leave that to the server
 * @param home            the engine's home folder for this job, or {@code null} to leave that to the server
 * @param logs            the folder for this job's log file, or {@code null} to leave that to the server
 * @param checkConfig     {@code true} to check definitions instead of producing a report
 * @param inputs          the report's input values by name
 * @param problems        what is wrong with the arguments
 */
public record CommandLine(String reportId, String controlMOrderId, String environment, String home, String logs,
                          boolean checkConfig, Map<String, String> inputs, List<String> problems) {

    private static final String REPORT_ID = "REPORT_ID";
    private static final String CONTROLM_ORDER_ID = "CONTROLM_ORDER_ID";
    private static final String CHECK_CONFIG = "CHECK_CONFIG";
    private static final String REPORT_ENV = "REPORT_ENV";
    private static final String REPORT_HOME = "REPORT_HOME";
    private static final String REPORT_LOGS = "REPORT_LOGS";

    /** Names a report cannot use for its own parameters. */
    public static final Set<String> RESERVED = Set.of(REPORT_ID, CONTROLM_ORDER_ID, CHECK_CONFIG, REPORT_ENV, REPORT_HOME,
            REPORT_LOGS);

    /** Report IDs are used in file names and on every log line, so only these characters are allowed. */
    private static final Pattern VALID_ID = Pattern.compile("[A-Za-z0-9_-]{1,100}");

    private static final String PREFIX = "--";
    private static final char ASSIGN = '=';
    /** The shortest argument with a name: {@code --X=}. */
    private static final int FIRST_ASSIGN = PREFIX.length() + 1;

    /**
     * Fails when the arguments have problems.
     *
     * @throws ReportException with exit code 3, listing every problem
     */
    void requireValid() {
        if (!problems.isEmpty()) {
            throw ReportException.invalid("The command line has problems", problems);
        }
    }

    /**
     * Reads the arguments. It never throws, because the run's log must start before problems can be reported.
     *
     * @param args the command-line arguments
     * @return the arguments, with any problems listed
     */
    public static CommandLine parse(String... args) {
        Map<String, String> values = new LinkedHashMap<>();
        List<String> problems = new ArrayList<>();
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            int equals = arg.indexOf(ASSIGN);
            if (!arg.startsWith(PREFIX) || equals < FIRST_ASSIGN) {
                // Without its value, which could be sensitive: which parameters are is not known yet.
                problems.add("Argument " + (i + 1) + (equals > 0 ? " (" + arg.substring(0, equals) + "=…)" : "")
                        + " is not in the form --NAME=value; a value with spaces needs quotes");
                continue;
            }
            String name = arg.substring(PREFIX.length(), equals);
            if (values.putIfAbsent(name, arg.substring(equals + 1).trim()) != null) {
                problems.add(name + " is given more than once");
            }
        }
        String check = values.remove(CHECK_CONFIG);
        boolean checkConfig = Boolean.TRUE.toString().equalsIgnoreCase(check);
        if (check != null && !checkConfig && !Boolean.FALSE.toString().equalsIgnoreCase(check)) {
            problems.add(CHECK_CONFIG + " must be true or false");
        }
        String reportId = blankToNull(values.remove(REPORT_ID));
        if (reportId == null) {
            if (!checkConfig) {
                problems.add(REPORT_ID + " is required");
            }
        } else if (!VALID_ID.matcher(reportId).matches()) {
            problems.add(REPORT_ID + " '" + reportId + "' may only contain letters, digits, _ and -");
            reportId = null;
        }
        String orderId = blankToNull(values.remove(CONTROLM_ORDER_ID));
        // Shown on every log line, so it must not be able to start a line of its own.
        if (orderId != null && !VALID_ID.matcher(orderId).matches()) {
            problems.add(CONTROLM_ORDER_ID + " may only contain letters, digits, _ and -");
            orderId = null;
        }
        String environment = blankToNull(values.remove(REPORT_ENV));
        String home = blankToNull(values.remove(REPORT_HOME));
        String logs = blankToNull(values.remove(REPORT_LOGS));
        if (checkConfig && !values.isEmpty()) {
            problems.add(CHECK_CONFIG + " does not use report parameters; remove " + String.join(", ", values.keySet()));
        }
        return new CommandLine(reportId, orderId, environment, home, logs, checkConfig,
                Collections.unmodifiableMap(values), List.copyOf(problems));
    }
}
