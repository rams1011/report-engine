package com.tx.report;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;

import java.time.Duration;

import static com.tx.report.run.ExitCode.INVALID;
import static com.tx.report.run.ExitCode.SUCCESS;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** The environment's {@code report.database} defaults, and a report's own {@code database:} block over them. */
class DatabaseSettingsTest extends EngineFixture {

    /** The built-in default of {@code report.database.query-timeout}, in src/main/resources/application.yaml. */
    private static final int BUILT_IN_QUERY_SECONDS = 300;
    private static final int ENVIRONMENT_QUERY_SECONDS = 42;
    private static final int REPORT_QUERY_SECONDS = 7;

    private static final DatabaseSettings DEFAULTS = new DatabaseSettings(
            Duration.ofSeconds(15), Duration.ofSeconds(300), Duration.ofSeconds(10), false);

    @Test
    void aReportWithoutItsOwnSettingsUsesTheBuiltInDefaults(CapturedOutput console) {
        assertExit(SUCCESS, runAll7(), console.getAll());
        assertOut(console, queryTimeout(BUILT_IN_QUERY_SECONDS));
    }

    @Test
    void anEnvironmentChangesTheDefaults(CapturedOutput console) throws Exception {
        appendSettings(environmentQueryTimeout());
        assertExit(SUCCESS, runAll7(), console.getAll());
        assertOut(console, queryTimeout(ENVIRONMENT_QUERY_SECONDS));
    }

    @Test
    void aReportOverridesTheEnvironment(CapturedOutput console) throws Exception {
        appendSettings(environmentQueryTimeout());
        writeReport(ALL7_YTD, withDatabase("queryTimeoutSeconds: " + REPORT_QUERY_SECONDS));
        assertExit(SUCCESS, runAll7(), console.getAll());
        assertOut(console, queryTimeout(REPORT_QUERY_SECONDS));
    }

    @ParameterizedTest
    @ValueSource(strings = {"connectionTimeoutSeconds", "queryTimeoutSeconds", "checkTimeoutSeconds"})
    void aReportTimeoutMustBeAtLeastOneSecond(String key, CapturedOutput console) throws Exception {
        writeReport(ALL7_YTD, withDatabase(key + ": 0"));
        assertExit(INVALID, runAll7(), console.getAll());
        assertConsole(console, "database." + key + " must be at least 1");
        assertNoReport();
    }

    @ParameterizedTest
    @ValueSource(strings = {"connection-timeout", "query-timeout", "check-timeout"})
    void anEnvironmentTimeoutMustBeAtLeastOneSecond(String key, CapturedOutput console) throws Exception {
        appendSettings("""
                  database:
                    %s: 500ms
                """.formatted(key));
        assertExit(INVALID, runAll7(), console.getAll());
        assertConsole(console, "report.database." + key + " must be set and at least 1s");
    }

    @Test
    void eachSettingTheReportLeavesOutKeepsTheDefault() {
        DatabaseSettings report = new DatabaseSettings(null, Duration.ofSeconds(REPORT_QUERY_SECONDS), null, true);
        assertEquals(new DatabaseSettings(DEFAULTS.connectionTimeout(), Duration.ofSeconds(REPORT_QUERY_SECONDS),
                DEFAULTS.checkTimeout(), true), DEFAULTS.overriddenBy(report));
        assertEquals(DEFAULTS, DEFAULTS.overriddenBy(DatabaseSettings.NONE));
    }

    /** Returns the fixture's report with one more line in its database block. */
    private static String withDatabase(String line) {
        return DEFINITION.replace(DATASOURCE, DATASOURCE + "  " + line + "\n");
    }

    /** Returns the settings lines that give the environment its own query timeout. */
    private static String environmentQueryTimeout() {
        return """
                  database:
                    query-timeout: %ds
                """.formatted(ENVIRONMENT_QUERY_SECONDS);
    }

    /** Returns the query timeout as the log shows it before each query. */
    private static String queryTimeout(int seconds) {
        return "at most " + seconds + " s";
    }
}
