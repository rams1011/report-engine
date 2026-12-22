package com.tx.report;

import com.tx.report.run.ExitCode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import tools.jackson.databind.JsonNode;

import java.nio.file.Files;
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
    void aJobCanChooseTheHomeFolder(CapturedOutput console) throws Exception {
        // The server's home has no settings at all, so everything must come from the job's.
        Path server = Files.createDirectory(home.resolve("server home"));
        System.setProperty(ReportEngineApplication.HOME_PROPERTY, server.toString());
        assertExit(SUCCESS, checkConfig("--REPORT_HOME=" + home));
        assertExit(SUCCESS, runAll7("--REPORT_HOME=" + home));
        assertEquals(List.of(ALL7_FILE), reports());
        assertFalse(log().isEmpty());
        assertFalse(Files.exists(server.resolve("logs")), console.getAll());
    }

    @Test
    void anEmptyHomeFolderLeavesItToTheServer() throws Exception {
        assertExit(SUCCESS, runAll7("--REPORT_HOME="));
        assertEquals(List.of(ALL7_FILE), reports());
    }

    @ParameterizedTest
    @ValueSource(strings = {"config", "C:/no/such/folder", "C:/a|b"})
    void aHomeFolderMustBeTheCompletePathOfAFolder(String folder, CapturedOutput console) throws Exception {
        assertExit(INVALID, runAll7("--REPORT_HOME=" + folder));
        String message = "REPORT_HOME is '" + folder + "'; it must be the complete path of an existing folder";
        assertConsole(console, message);
        assertTrue(log().get(0).at("/message").asString().contains(message), log().toString());
        assertNoReport();
    }

    @Test
    void theLogsCanGoToAnotherFolder() throws Exception {
        // The server's folder; the job's own wins. Both are created.
        System.setProperty(ReportEngineApplication.LOGS_PROPERTY, home.resolve("server logs").toString());
        assertExit(SUCCESS, runAll7());
        assertEquals(1, files("server logs").size());
        assertExit(SUCCESS, runAll7("--REPORT_LOGS=" + home.resolve("job/logs")));
        assertExit(SUCCESS, checkConfig("--REPORT_LOGS=" + home.resolve("job/logs")));
        assertEquals(2, files("job/logs").size());
        assertEquals(1, files("server logs").size());
        assertFalse(Files.exists(home.resolve("logs")));
    }

    @Test
    void aFailedStartIsLoggedInThatFolderToo() throws Exception {
        assertExit(INVALID, runAll7("--REPORT_LOGS=" + home.resolve("job logs"), "--REPORT_ENV=other"));
        assertEquals(1, files("job logs").size());
        assertFalse(Files.exists(home.resolve("logs")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"logs", "C:/a|b", "FILE"})
    void aLogFolderMustBeUsable(String folder, CapturedOutput console) throws Exception {
        // FILE: a file is in the way.
        String logs = folder.equals("FILE") ? Files.createFile(home.resolve("taken")).toString() : folder;
        assertExit(INVALID, runAll7("--REPORT_LOGS=" + logs));
        String message = "REPORT_LOGS is '" + logs + "'; it must be the complete path of a folder that the engine's account can write to";
        assertConsole(console, message);
        assertTrue(log().get(0).at("/message").asString().contains(message), "logged in the home folder: " + log());
        assertNoReport();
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

    @Test
    void aReportCanNameItsOwnFolderForEveryEnvironment(CapturedOutput console) throws Exception {
        // The same definition in every environment: {REPORT_ENV} keeps their files apart, and no settings name the folder.
        writeReport(ALL7_YTD, ownFolder("{REPORT_ENV}/all7/{REPORT_YEAR}")
                .replace("fileName: \"quicksolver", "fileName: \"{REPORT_ENV}_quicksolver"));
        for (String environment : List.of(ONE, TWO)) {
            environment(environment, "${report.home}/" + environment);
            serverEnvironment(environment);
            assertExit(SUCCESS, runAll7());
            assertEquals(List.of(environment + "_" + ALL7_FILE), files("reports/" + environment + "/all7/2026"));
            assertEquals(List.of(), files(environment));
        }
        assertOut(console, "to folder " + home.resolve("reports/two/all7/2026"));
    }

    @Test
    void anEnvironmentCanLimitTheFoldersADefinitionNames(CapturedOutput console) throws Exception {
        writeReport(ALL7_YTD, ownFolder("{REPORT_ENV}/all7"));
        for (String environment : List.of(ONE, TWO)) {
            write("config/application-" + environment + ".yaml",
                    "report:\n  allowed-folders: [ \"D:/elsewhere\", \"${report.home}/reports/one\" ]\n");
        }
        serverEnvironment(ONE);
        assertExit(SUCCESS, checkConfig());
        assertExit(SUCCESS, runAll7());
        assertEquals(List.of(ALL7_FILE), files("reports/one/all7"));

        serverEnvironment(TWO);
        String notAllowed = "destination.folder " + home.resolve("reports/two/all7")
                + " is not below a folder of report.allowed-folders in environment two";
        assertExit(INVALID, checkConfig());
        assertOut(console, notAllowed);
        assertExit(INVALID, runAll7());
        assertConsole(console, notAllowed);
        assertEquals(List.of(), files("reports/two"));
    }

    @Test
    void withoutAllowedFoldersADefinitionMayNameAnyFolder() throws Exception {
        writeReport(ALL7_YTD, ownFolder("anywhere"));
        assertExit(SUCCESS, checkConfig());
        assertExit(SUCCESS, runAll7());
        assertEquals(List.of(ALL7_FILE), files("reports/anywhere"));
    }

    /** Returns the fixture's definition with a complete folder of its own below {@code reports} in the home folder. */
    private String ownFolder(String below) {
        String reports = home.resolve("reports").toString().replace('\\', '/');
        return DEFINITION.replace("{ target: FINANCE_REPORTS }", "{ folder: \"" + reports + "/" + below + "\" }");
    }
}
