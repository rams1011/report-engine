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
        assertExit(SUCCESS, runSales("--CONTROLM_ORDER_ID=" + ORDER_ID));

        assertEquals(List.of(SALES_FILE), reports());
        assertEquals(List.of(List.of("Region 007, 10/01/2025 to 12/31/2025"), List.of("Item", "Amount"),
                List.of("Laptop", "700"), List.of("Mouse", "20.5")), rows(SALES_FILE));
        assertOut(console, "Dataset sales: 2 rows");
        assertOut(console, SALES_FILE);
    }

    @Test
    void theReportIdCanBeUsedEverywhereWithoutDeclaringIt(CapturedOutput console) throws Exception {
        writeReport(SALES_QTR, DEFINITION
                .replace("fileName: \"sales_", "fileName: \"{REPORT_ID}_sales_")
                .replace("{ target: SALES_REPORTS }", "{ target: SALES_REPORTS, path: \"{REPORT_ID}\" }"));
        writeSql("sales.sql", QUERY.replace("SELECT item AS ITEM", "SELECT :REPORT_ID || ' ' || item AS ITEM"));
        template(new String[][] {{"Report {{REPORT_ID}}"}, {"{{sales.ITEM}}"}});

        assertExit(SUCCESS, runSales());
        assertEquals(List.of("SALES_QTR_sales_2025Q4.xlsx"), files("output/SALES_QTR"));
        assertEquals(List.of(List.of("Report SALES_QTR"), List.of("SALES_QTR Laptop"), List.of("SALES_QTR Mouse")),
                rows("SALES_QTR/SALES_QTR_sales_2025Q4.xlsx"));
        assertOut(console, "REPORT_ID = 'SALES_QTR' (built in)");
        assertExit(SUCCESS, checkConfig());
    }

    @Test
    void everyLogLineCarriesTheIds(CapturedOutput console) throws Exception {
        runSales("--CONTROLM_ORDER_ID=" + ORDER_ID);

        List<JsonNode> lines = log();
        Set<String> traces = new HashSet<>();
        Set<String> spans = new HashSet<>();
        for (JsonNode line : lines) {
            assertEquals(SALES_QTR, line.at("/report/id").asString(), line.toString());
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
        assertExit(SUCCESS, runSales());
        assertExit(SUCCESS, runSales());
        assertEquals(List.of(SALES_FILE), reports());
        assertEquals(2, log().stream().map(line -> line.at("/trace/id").asString()).distinct().count());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "--REPORT_YEAR=2025                                                  | REPORT_ID is required",
            "--REPORT_ID=../x                                                    | may only contain letters",
            "--REPORT_ID=NOTHING                                                 | There is no report NOTHING",
            "--REPORT_ID=SALES_QTR --REPORT_YEAR=2025                            | REPORT_QUARTER: is required",
            "--REPORT_ID=SALES_QTR --REPORT_YEAR=2025 --REPORT_QUARTER=5         | REPORT_QUARTER: 5 is above the maximum of 4",
            "--REPORT_ID=SALES_QTR --REPORT_YEAR=2025 --REPORT_QUARTER=four      | REPORT_QUARTER: 'four' is not a whole number",
            "--REPORT_ID=SALES_QTR --REPORT_YEAR=2025 --REPORT_QUARTER=4 --X=1   | X is not an input parameter",
            "--REPORT_ID=SALES_QTR --REPORT_YEAR=2025 REPORT_QUARTER=4           | is not in the form --NAME=value",
            "--REPORT_ID=SALES_QTR --REPORT_YEAR=2025 --REPORT_QUARTER=4 --report.output-folder=x | report.output-folder is not an input parameter"})
    void wrongArgumentsGiveExitCode3(String arguments, String message, CapturedOutput console) throws Exception {
        assertExit(INVALID, run(arguments.trim().split(" ")));
        assertOut(console, message);
        assertTrue(log().stream().anyMatch(line -> line.at("/message").asString().contains(message)));
        assertNoReport();
    }

    @Test
    void aWrongDefinitionGivesExitCode3AndEveryProblem(CapturedOutput console) throws Exception {
        writeReport(SALES_QTR, DEFINITION
                .replace("owner: finance", "owner:")
                .replace("quarterEnd(REPORT_YEAR", "quarterEnd(YEAR")
                .replace("templates/sales.xlsx", "templates/none.xlsx")
                .replace("{REPORT_YEAR}Q", "{JAHR}Q"));
        writeSql("sales.sql", "DELETE FROM sale WHERE region = :AREA");
        assertExit(INVALID, runSales());
        assertOut(console, "owner is missing", "YEAR is not a parameter defined above it", "none.xlsx does not exist",
                "{JAHR} is not a parameter", "sql/sales.sql must be a SELECT query", "uses :AREA, which is not a parameter");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "owner: finance   | ownr: finance      | ownr",
            "owner: finance   | 'owner: a\nowner: b' | owner",
            "formatVersion: 1 | formatVersion: 2   | formatVersion must be 1",
            "type: LocalDate, | type: Date,        | type 'Date' is not known; use one of String, Integer"})
    void unreadableYamlGivesExitCode3(String original, String replacement, String message, CapturedOutput console) throws Exception {
        writeReport(SALES_QTR, DEFINITION.replace(original, replacement));
        assertExit(INVALID, runSales());
        assertOut(console, message);
    }

    @Test
    void aTemplateNameWithoutDataGivesExitCode2AndNoFile(CapturedOutput console) throws Exception {
        template("{{sales.ITEM}}", "{{sales.AMUONT}}");
        assertExit(REPORT_FAILURE, runSales());
        assertOut(console, "sales.AMUONT");
        assertNoReport();
    }

    @Test
    void aFailedQueryGivesExitCode2AndTheFailedStep(CapturedOutput console) throws Exception {
        writeSql("sales.sql", "SELECT nothing FROM sale");
        assertExit(REPORT_FAILURE, runSales());
        JsonNode error = log().stream().filter(line -> line.at("/log/level").asString().equals("ERROR")).findFirst().orElseThrow();
        assertEquals("query sales", error.at("/report/step").asString(), error.toString());
        assertEquals(SALES_QTR, error.at("/report/id").asString());
        assertTrue(error.at("/error/stack_trace").asString().contains("	at "), "the details are in the log file");
        assertFalse(console.getAll().contains("	at "), "the console is for Control-M: " + console.getAll());
    }

    @Test
    void columnsNeedTheirOwnNames(CapturedOutput console) throws Exception {
        writeSql("sales.sql", "SELECT item, amount AS ITEM FROM sale");
        assertExit(INVALID, runSales());
        assertOut(console, "more than one column ITEM");
    }

    @Test
    void anUnreachableDatabaseGivesExitCode1() throws Exception {
        // Nothing listens on this port, so the connection is refused.
        settings(UNREACHABLE_DATABASE);
        assertExit(TEMPORARY_FAILURE, runSales());
        assertNoReport();
    }

    @Test
    void aPasswordInTheSettingsIsRefused(CapturedOutput console) throws Exception {
        settings("jdbc:sqlserver://db;user=x;password=hunter2");
        assertExit(INVALID, runSales());
        assertConsole(console, "must not contain a password");
        assertFalse(console.getAll().contains("hunter2"), "the password must not be printed");
        assertFalse(log().toString().contains("hunter2"), "the password must not be logged");
        assertStartFailureIsLogged();
    }

    @Test
    void unreadableSettingsAreStillLoggedWithTheIds() throws Exception {
        write("config/application.yaml", "report: [unclosed");
        assertExit(INVALID, runSales());
        assertStartFailureIsLogged();
    }

    private void assertStartFailureIsLogged() throws IOException {
        List<JsonNode> lines = log();
        assertFalse(lines.isEmpty());
        for (JsonNode line : lines) {
            assertEquals(SALES_QTR, line.at("/report/id").asString(), line.toString());
            assertTrue(line.at("/trace/id").asString().matches(TRACE_ID), line.toString());
        }
    }
}
