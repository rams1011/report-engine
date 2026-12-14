package com.tx.report;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.system.CapturedOutput;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What someone can see about a run afterwards, on the console and in Elastic. */
class RunDetailsLogTest extends EngineFixture {

    private static final String SECRET = "S3CRET";

    private static final String REPORT = DEFINITION
            .replace("datasets:", String.join("\n",
                    "  - { name: ITEMS,     type: String,    source: input, required: true, multiple: true }",
                    "  - { name: TAX_ID,    type: String,    source: input, sensitive: true, pattern: \"[A-Z0-9]+\" }",
                    "  - { name: LAST_SALE, type: LocalDate, source: lookup, query: ../sql/last.sql }",
                    "datasets:"));

    private static final String[] RUN = {"--REPORT_ID=SALES_QTR", "--REPORT_YEAR=2025", "--REPORT_QUARTER=4",
            "--ITEMS=Mouse,Laptop", "--TAX_ID=" + SECRET};

    @BeforeEach
    void addParameters() throws Exception {
        write("definitions/reports/SALES_QTR.yaml", REPORT);
        write("definitions/sql/sales.sql", QUERY.replace("WHERE ", "WHERE item IN (:ITEMS) AND :TAX_ID IS NOT NULL AND"));
        write("definitions/sql/last.sql", "SELECT MAX(sold_on) FROM sale WHERE region = :REGION");
    }

    @Test
    void theRunCanBeUnderstoodFromItsLog(CapturedOutput console) throws Exception {
        assertEquals(0, run(RUN), console.getAll());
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
        write("definitions/sql/sales.sql", "SELECT nothing FROM sale WHERE item = :TAX_ID AND region = :REGION");
        assertEquals(2, run(RUN));
        assertTrue(console.getOut().contains("With TAX_ID = (hidden), REGION = '007'"), console.getOut());
        assertTrue(console.getOut().contains("SELECT nothing FROM sale"), console.getOut());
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
        assertEquals(3, run(RUN[0], RUN[1], RUN[2], RUN[3], argument));
        assertTrue(console.getOut().contains(message), console.getOut());
        assertSecretIsHidden(console);
    }

    @Test
    void aValueCannotForgeALogLine(CapturedOutput console) {
        run(RUN[0], RUN[1], RUN[2], "--ITEMS=Mouse\n2026-01-01 00:00:00 INFO  forged");
        assertFalse(console.getOut().lines().anyMatch(line -> line.startsWith("2026-01-01 00:00:00")), console.getOut());
    }

    private void assertSecretIsHidden(CapturedOutput console) throws Exception {
        assertFalse(console.getAll().contains(SECRET), "on the console: " + console.getAll());
        assertFalse(log().toString().contains(SECRET), "in the log file");
    }
}
