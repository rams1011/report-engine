package com.tx.report;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.system.CapturedOutput;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static com.tx.report.run.ExitCode.SUCCESS;
import static com.tx.report.run.ExitCode.TEMPORARY_FAILURE;
import static com.tx.report.run.ExitCode.REPORT_FAILURE;
import static com.tx.report.run.ExitCode.INVALID;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Whole runs, from the command line to the Excel file, against an H2 database in SQL Server mode. */
class ReportEngineApplicationTest extends EngineFixture {

    private static final String ORDER_ID = "0a1b2";

    @Test
    void producesTheReport(CapturedOutput console) throws Exception {
        assertExit(SUCCESS, runAll7("--CONTROLM_ORDER_ID=" + ORDER_ID));

        assertEquals(List.of(ALL7_FILE), reports());
        List<List<String>> rows = rows(ALL7_FILE);
        assertEquals(List.of(List.of("QuickSolver-All7"), List.of("Premium and Surcharge YTD Report")), rows.subList(0, 2));
        assertTrue(rows.get(2).get(0).matches("Run Date: \\d\\d/\\d\\d/\\d{4} \\d\\d:\\d\\d:\\d\\d [AP]M"), rows.get(2).toString());
        assertEquals(List.of("YTD Through: 10/2026"), rows.get(3));
        assertEquals(ALL7_ROWS, dataRows(ALL7_FILE));
        assertOut(console, "Dataset dwp: 2 rows", "Dataset surcharge: 2 rows");
        assertOut(console, ALL7_FILE);
    }

    @Test
    void theReportIdCanBeUsedEverywhereWithoutDeclaringIt(CapturedOutput console) throws Exception {
        writeReport(ALL7_YTD, DEFINITION
                .replace("fileName: \"quicksolver_all7_ytd_", "fileName: \"{REPORT_ID}_")
                .replace("{ target: FINANCE_REPORTS }", "{ target: FINANCE_REPORTS, path: \"{REPORT_ID}\" }"));
        writeSql("all7-surcharge.sql", SURCHARGE_QUERY.replace("surcharge_desc        AS SURCHARGE_TEXT",
                "MAX(:REPORT_ID || ' ' || surcharge_desc) AS SURCHARGE_TEXT"));
        templateCells("A1", "Report {{REPORT_ID}}");

        assertExit(SUCCESS, runAll7());
        String file = "QUICKSOLVER_ALL7_YTD_202610.xlsx";
        assertEquals(List.of(file), files("output/QUICKSOLVER_ALL7_YTD"));
        assertEquals(List.of("Report QUICKSOLVER_ALL7_YTD"), rows("QUICKSOLVER_ALL7_YTD/" + file).get(0));
        assertEquals(surcharge("01", "$1,011.00", "QUICKSOLVER_ALL7_YTD Late filing surcharge"),
                dataRows("QUICKSOLVER_ALL7_YTD/" + file).get(2));
        assertOut(console, "REPORT_ID = 'QUICKSOLVER_ALL7_YTD' (built in)");
        assertExit(SUCCESS, checkConfig());
    }

    @Test
    void everyLogLineCarriesTheIds(CapturedOutput console) throws Exception {
        runAll7("--CONTROLM_ORDER_ID=" + ORDER_ID);

        List<JsonNode> lines = log();
        Set<String> traces = new HashSet<>();
        Set<String> spans = new HashSet<>();
        for (JsonNode line : lines) {
            assertEquals(ALL7_YTD, line.at("/report/id").asString(), line.toString());
            assertEquals(ORDER_ID, line.at("/controlm/order_id").asString(), line.toString());
            traces.add(line.at("/trace/id").asString());
            spans.add(line.at("/span/id").asString());
        }
        assertEquals(1, traces.size());
        String trace = traces.iterator().next();
        assertTrue(trace.matches(TRACE_ID), trace);
        assertTrue(spans.stream().allMatch(span -> span.matches("[0-9a-f]{16}")), spans.toString());
        assertTrue(spans.size() >= 3, "one span each for the run, the query and the file: " + spans);
        assertTrue(console.getOut().contains(trace), "the trace ID leads from Control-M to Elastic");
    }

    @Test
    void aRerunReplacesTheFileAndHasItsOwnTrace() throws Exception {
        assertExit(SUCCESS, runAll7());
        assertExit(SUCCESS, runAll7());
        assertEquals(List.of(ALL7_FILE), reports());
        assertEquals(2, log().stream().map(line -> line.at("/trace/id").asString()).distinct().count());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "--REPORT_YEAR=2026                                                        | REPORT_ID is required",
            "--REPORT_ID=../x                                                          | may only contain letters",
            "--REPORT_ID=NOTHING                                                       | There is no report NOTHING",
            "--REPORT_ID=QUICKSOLVER_ALL7_YTD --REPORT_YEAR=2026                       | REPORT_MONTH: is required",
            "--REPORT_ID=QUICKSOLVER_ALL7_YTD --REPORT_YEAR=2026 --REPORT_MONTH=13     | REPORT_MONTH: 13 is above the maximum of 12",
            "--REPORT_ID=QUICKSOLVER_ALL7_YTD --REPORT_YEAR=2026 --REPORT_MONTH=ten    | REPORT_MONTH: 'ten' is not a whole number",
            "--REPORT_ID=QUICKSOLVER_ALL7_YTD --REPORT_YEAR=2026 --REPORT_MONTH=10 --X=1 | X is not an input parameter",
            "--REPORT_ID=QUICKSOLVER_ALL7_YTD --REPORT_YEAR=2026 REPORT_MONTH=10       | is not in the form --NAME=value",
            "--REPORT_ID=QUICKSOLVER_ALL7_YTD --REPORT_YEAR=2026 --REPORT_MONTH=10 --report.output-folder=x | report.output-folder is not an input parameter"})
    void wrongArgumentsGiveExitCode3(String arguments, String message, CapturedOutput console) throws Exception {
        assertExit(INVALID, run(arguments.trim().split(" ")));
        assertOut(console, message);
        assertTrue(log().stream().anyMatch(line -> line.at("/message").asString().contains(message)));
        assertNoReport();
    }

    @Test
    void aWrongDefinitionGivesExitCode3AndEveryProblem(CapturedOutput console) throws Exception {
        writeReport(ALL7_YTD, DEFINITION
                .replace("owner: finance-reports", "owner:")
                .replace("monthEnd(REPORT_YEAR", "monthEnd(YEAR")
                .replace("templates/quicksolver-all7-ytd.xlsx", "templates/none.xlsx")
                .replace("{REPORT_YEAR}{REPORT_MONTH:00}", "{JAHR}{REPORT_MONTH:00}"));
        writeSql("all7-dwp.sql", "DELETE FROM premium WHERE company_cd = :COMPANY");
        assertExit(INVALID, runAll7());
        assertOut(console, "owner is missing", "YEAR is not a parameter defined above it", "none.xlsx does not exist",
                "{JAHR} is not a parameter", "sql/all7-dwp.sql must be a SELECT query", "uses :COMPANY, which is not a parameter");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "owner: finance-reports | ownr: finance-reports | ownr",
            "owner: finance-reports | 'owner: a\nowner: b' | owner",
            "formatVersion: 1 | formatVersion: 2   | formatVersion must be 1",
            "type: LocalDate, | type: Date,        | type 'Date' is not known; use one of String, Integer"})
    void unreadableYamlGivesExitCode3(String original, String replacement, String message, CapturedOutput console) throws Exception {
        writeReport(ALL7_YTD, DEFINITION.replace(original, replacement));
        assertExit(INVALID, runAll7());
        assertOut(console, message);
    }

    @Test
    void aTemplateNameWithoutDataGivesExitCode2AndNoFile(CapturedOutput console) throws Exception {
        templateCells("C8", "{{dwp.WRITEN_PREMIUM}}");
        assertExit(REPORT_FAILURE, runAll7());
        assertOut(console, "dwp.WRITEN_PREMIUM");
        assertNoReport();
    }

    @Test
    void aFailedQueryGivesExitCode2AndTheFailedStep(CapturedOutput console) throws Exception {
        writeSql("all7-dwp.sql", "SELECT nothing FROM premium");
        assertExit(REPORT_FAILURE, runAll7());
        JsonNode error = log().stream().filter(line -> line.at("/log/level").asString().equals("ERROR")).findFirst().orElseThrow();
        assertEquals("query dwp", error.at("/report/step").asString(), error.toString());
        assertEquals(ALL7_YTD, error.at("/report/id").asString());
        assertTrue(error.at("/error/stack_trace").asString().contains("	at "), "the details are in the log file");
        assertFalse(console.getAll().contains("	at "), "the console is for Control-M: " + console.getAll());
    }

    @Test
    void columnsNeedTheirOwnNames(CapturedOutput console) throws Exception {
        writeSql("all7-dwp.sql", "SELECT company_cd, standard_premium AS COMPANY_CD FROM premium");
        assertExit(INVALID, runAll7());
        assertOut(console, "more than one column COMPANY_CD");
    }

    @Test
    void anUnreachableDatabaseGivesExitCode1() throws Exception {
        // Nothing listens on this port, so the connection is refused.
        settings(UNREACHABLE_DATABASE);
        assertExit(TEMPORARY_FAILURE, runAll7());
        assertNoReport();
    }

    @Test
    void aPasswordInTheSettingsIsRefused(CapturedOutput console) throws Exception {
        settings("jdbc:sqlserver://db;user=x;password=hunter2");
        assertExit(INVALID, runAll7());
        assertConsole(console, "must not contain a password");
        assertFalse(console.getAll().contains("hunter2"), "the password must not be printed");
        assertFalse(log().toString().contains("hunter2"), "the password must not be logged");
        assertStartFailureIsLogged();
    }

    @Test
    void unreadableSettingsAreStillLoggedWithTheIds() throws Exception {
        write("config/application.yaml", "report: [unclosed");
        assertExit(INVALID, runAll7());
        assertStartFailureIsLogged();
    }

    /** Asserts that the log file has the failure, with the report and trace IDs. */
    private void assertStartFailureIsLogged() throws IOException {
        List<JsonNode> lines = log();
        assertFalse(lines.isEmpty());
        for (JsonNode line : lines) {
            assertEquals(ALL7_YTD, line.at("/report/id").asString(), line.toString());
            assertTrue(line.at("/trace/id").asString().matches(TRACE_ID), line.toString());
        }
    }
}
