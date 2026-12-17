package com.tx.report;

import com.tx.report.run.ExitCode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import tools.jackson.databind.JsonNode;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static com.tx.report.run.ExitCode.SUCCESS;
import static com.tx.report.run.ExitCode.INVALID;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The same definitions in several environments, each with its own folders. */
class EnvironmentTest extends EngineFixture {

    private static final String ONE = "one";
    private static final String TWO = "two";

    @Test
    void eachEnvironmentHasItsOwnFolderAndEachReportItsOwnPath(CapturedOutput console) throws Exception {
        write("definitions/reports/" + ALL7_YTD + ".yaml",
                DEFINITION.replace("target: FINANCE_REPORTS", "target: FINANCE_REPORTS, path: \"all7/{REPORT_YEAR}\""));
        for (String environment : List.of(ONE, TWO)) {
            environment(environment, "${report.home}/" + environment);
            serverEnvironment(environment.toUpperCase());
            assertExit(SUCCESS, runAll7());
            assertEquals(List.of(ALL7_FILE), files(environment + "/all7/2026"));
            assertOut(console, "started in environment " + environment);
        }
        assertNoReport();
        for (JsonNode line : log()) {
            assertTrue(line.at("/service/environment").asString().matches("one|two"), line.toString());
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "''     | REPORT_ENV is not set",
            "other  | application-other.yaml does not exist",
            "../uat | may only contain letters",
            "a,b    | may only contain letters"})
    void withoutAValidEnvironmentNothingRuns(String environment, String message, CapturedOutput console) throws Exception {
        serverEnvironment(environment);
        assertExit(INVALID, runAll7());
        assertConsole(console, message);
        assertTrue(log().get(0).at("/message").asString().contains(message), log().toString());
        assertNoReport();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "''  | one  | SUCCESS | started in environment one",
            "''  | TWO  | SUCCESS | started in environment two",
            "two | Two  | SUCCESS | started in environment two",
            "two | ''   | SUCCESS | started in environment two",
            "two | one  | INVALID | the job asks for environment one, but this server only runs two",
            "''  | ''   | INVALID | REPORT_ENV is not set",
            "''  | prod | INVALID | application-prod.yaml does not exist",
            "''  | ../x | INVALID | may only contain letters"})
    void aJobChoosesOnlyWhereTheServerDoesNot(String server, String job, ExitCode exitCode, String message,
                                              CapturedOutput console) throws Exception {
        environment(ONE, "${report.home}/" + ONE);
        environment(TWO, "${report.home}/" + TWO);
        serverEnvironment(server);
        assertExit(exitCode, runAll7("--REPORT_ENV=" + job));
        assertConsole(console, message);
        for (String environment : List.of(ONE, TWO)) {
            assertEquals(message.endsWith("started in environment " + environment) ? 1 : 0, files(environment).size(), environment);
        }
    }

    @Test
    void oneEnvironmentOfASharedServerCanBeChecked(CapturedOutput console) throws Exception {
        environment(ONE, "${report.home}/" + ONE);
        serverEnvironment("");
        assertExit(SUCCESS, checkConfig("--REPORT_ENV=" + ONE));
        assertOut(console, "Checking the configuration of environment one");
    }

    @Test
    void anUnknownDestinationIsFoundBeforeAnyQueryRuns(CapturedOutput console) throws Exception {
        writeReport(ALL7_YTD, DEFINITION.replace(FINANCE_REPORTS, "OTHER"));
        assertExit(INVALID, runAll7());
        assertOut(console, "This environment has no destination OTHER");
        assertFalse(console.getOut().contains("Dataset dwp"), console.getOut());
    }

    @ParameterizedTest
    @ValueSource(strings = {"reports/out", ""})
    void aDestinationNeedsACompletePath(String folder, CapturedOutput console) throws Exception {
        environment(ENVIRONMENT, folder);
        assertExit(INVALID, runAll7());
        assertConsole(console, "report.destinations.FINANCE_REPORTS.folder");
    }

    @Test
    void aDestinationCanBeAShare() {
        var share = new EngineSettings.Destination("//files/finance/uat");
        TestSettings.withDestinations("uat", Map.of("FINANCE", share));
        assertEquals(Path.of("\\\\files\\finance\\uat"), share.path());
    }
}
