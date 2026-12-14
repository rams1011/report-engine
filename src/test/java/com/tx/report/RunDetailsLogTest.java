package com.tx.report;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.system.CapturedOutput;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.tx.report.run.ExitCode.SUCCESS;
import static com.tx.report.run.ExitCode.REPORT_FAILURE;
import static com.tx.report.run.ExitCode.INVALID;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What someone can see about a run afterwards, on the console and in Elastic. */
class RunDetailsLogTest extends EngineFixture {

    /** A console line: time, level, the IDs in brackets, then the message. */
    private static final String LOG_LINE = "\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2} [A-Z]+ +\\[.*] .*";
    private static final String ORDER_ID = "0A1B2";

    private static final String SECRET = "S3CRET";

    private static final String REPORT = DEFINITION
            .replace("datasets:", String.join("\n",
                    "  - { name: ITEMS,     type: String,    source: input, required: true, multiple: true }",
                    "  - { name: TAX_ID,    type: String,    source: input, sensitive: true, pattern: \"[A-Z0-9]+\" }",
                    "  - { name: LAST_SALE, type: LocalDate, source: lookup, query: ../sql/last.sql }",
                    "datasets:"));

    private static final String ITEMS = "--ITEMS=Mouse,Laptop";
    private static final String TAX_ID = "--TAX_ID=" + SECRET;

    @BeforeEach
    void addParameters() throws Exception {
        writeReport(SALES_QTR, REPORT);
        writeSql("sales.sql", QUERY.replace("WHERE ", "WHERE item IN (:ITEMS) AND :TAX_ID IS NOT NULL AND"));
        writeSql("last.sql", "SELECT MAX(sold_on) FROM sale WHERE region = :REGION");
    }

    @Test
    void theRunCanBeUnderstoodFromItsLog(CapturedOutput console) throws Exception {
        assertExit(SUCCESS, runSales(ITEMS, TAX_ID), console.getAll());
        for (String detail : List.of(
                "Running as " + System.getProperty("user.name"),
                "Inputs: REPORT_YEAR = '2025', REPORT_QUARTER = '4', ITEMS = 'Mouse,Laptop', TAX_ID = (hidden)",
                "REPORT_YEAR = 2025 (input)", "REGION = '007' (fixed)", "PERIOD_END = 2025-12-31 (derived)",
                "ITEMS = ['Mouse', 'Laptop'] (input)", "TAX_ID = (hidden) (input)", "LAST_SALE = 2026-01-01 (lookup)",
                "Lookup LAST_SALE: running sql/last.sql on SALES_DB (jdbc:h2:mem:sales), at most 300 s",
                "SELECT MAX(sold_on) FROM sale WHERE region = :REGION",
                "Dataset sales: running sql/sales.sql on SALES_DB",
                "With ITEMS = ['Mouse', 'Laptop'], TAX_ID = (hidden), REGION = '007', PERIOD_START = 2025-10-01, PERIOD_END = 2025-12-31",
                "SELECT item AS ITEM, amount AS AMOUNT",
                "Dataset sales: 2 rows in ", "Columns: ITEM, AMOUNT",
                "Writing sales_2025Q4.xlsx from template templates/sales.xlsx to destination SALES_REPORTS")) {
            assertTrue(console.getOut().contains(detail), detail + " is not on the console: " + console.getOut());
            assertTrue(log().stream().anyMatch(line -> line.at("/message").asString().contains(detail)), detail + " is not in the log file");
        }
        assertSecretIsHidden(console);
    }

    @Test
    void aFailedQueryIsInTheLogWithItsValues(CapturedOutput console) throws Exception {
        writeSql("sales.sql", "SELECT nothing FROM sale WHERE item = :TAX_ID AND region = :REGION");
        assertExit(REPORT_FAILURE, runSales(ITEMS, TAX_ID));
        assertOut(console, "With TAX_ID = (hidden), REGION = '007'");
        assertOut(console, "SELECT nothing FROM sale");
        assertSecretIsHidden(console);
    }

    @ParameterizedTest
    @CsvSource({
            "--TAX_ID=S3CRET!,  TAX_ID: its value is not valid (hidden",
            "--TAX_IDD=S3CRET,  TAX_IDD = (hidden",
            "TAX_ID=S3CRET,     Argument 5 (TAX_ID=…) is not in the form",
            "S3CRET,            Argument 5 is not in the form",
            "--TAX ID=S3CRET,   TAX ID"})
    void aWrongSensitiveInputIsNotShownEither(String argument, String message, CapturedOutput console) throws Exception {
        assertExit(INVALID, runSales(ITEMS, argument));
        assertOut(console, message);
        assertSecretIsHidden(console);
    }

    @Test
    void aValueCannotForgeALogLine(CapturedOutput console) {
        runSales("--ITEMS=Mouse\n2026-01-01 00:00:00 INFO  forged");
        assertFalse(console.getOut().lines().anyMatch(line -> line.startsWith("2026-01-01 00:00:00")), console.getOut());
    }

    @Test
    void anOrderIdCannotForgeALogLine(CapturedOutput console) {
        assertExit(INVALID, runSales(ITEMS, "--CONTROLM_ORDER_ID=0A1B2\n2026-01-01 00:00:00 INFO  forged"));
        assertOut(console, "CONTROLM_ORDER_ID may only contain letters, digits, _ and -");
        assertFalse(console.getOut().lines().anyMatch(line -> line.startsWith("2026-01-01 00:00:00")), console.getOut());
    }

    @Test
    void theConsoleShowsTheRunsIdsOnEveryLine(CapturedOutput console) {
        assertExit(SUCCESS, runSales(ITEMS, "--CONTROLM_ORDER_ID=" + ORDER_ID));
        List<String> lines = console.getOut().lines().filter(line -> line.matches(LOG_LINE)).toList();
        assertFalse(lines.isEmpty(), console.getOut());
        Matcher trace = Pattern.compile("trace ID (" + TRACE_ID + ")").matcher(console.getOut());
        assertTrue(trace.find(), console.getOut());
        for (String line : lines) {
            for (String id : List.of("report.id=" + SALES_QTR, "controlm.order_id=" + ORDER_ID, "trace.id=" + trace.group(1))) {
                assertTrue(line.contains(id), id + " is missing in: " + line);
            }
            assertTrue(line.matches(".*span\\.id=[0-9a-f]{16}.*"), line);
        }
        assertTrue(lines.stream().anyMatch(line -> line.contains("report.step=query sales")), console.getOut());
    }

    private void assertSecretIsHidden(CapturedOutput console) throws Exception {
        assertFalse(console.getAll().contains(SECRET), "on the console: " + console.getAll());
        assertFalse(log().toString().contains(SECRET), "in the log file");
    }
}
