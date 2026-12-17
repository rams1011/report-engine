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

/** What someone can see about a run of the All7 YTD report afterwards, on the console and in Elastic. */
class RunDetailsLogTest extends EngineFixture {

    /** A console line: time, level, the IDs in brackets, then the message. */
    private static final String LOG_LINE = "\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2} [A-Z]+ +\\[.*] .*";
    private static final String ORDER_ID = "0A1B2";

    private static final String SECRET = "S3CRET";

    private static final String REPORT = DEFINITION
            .replace("datasets:", String.join("\n",
                    "  - { name: COMPANIES,          type: String,    source: input, required: true, multiple: true }",
                    "  - { name: ACCOUNT_NAME,       type: String,    source: input, sensitive: true, pattern: \"[A-Z0-9]+\" }",
                    "  - { name: LAST_PREMIUM_MONTH, type: LocalDate, source: lookup, query: ../sql/last.sql }",
                    "datasets:"));

    private static final String COMPANIES = "--COMPANIES=01,02";
    private static final String ACCOUNT_NAME = "--ACCOUNT_NAME=" + SECRET;

    @BeforeEach
    void addParameters() throws Exception {
        writeReport(ALL7_YTD, REPORT);
        writeSql("all7-dwp.sql", DWP_QUERY.replace("WHERE ", "WHERE company_cd IN (:COMPANIES) AND :ACCOUNT_NAME IS NOT NULL AND "));
        writeSql("last.sql", "SELECT MAX(premium_month) FROM premium WHERE premium_month > :YTD_START");
    }

    @Test
    void theRunCanBeUnderstoodFromItsLog(CapturedOutput console) throws Exception {
        assertExit(SUCCESS, runAll7(COMPANIES, ACCOUNT_NAME), console.getAll());
        for (String detail : List.of(
                "Running as " + System.getProperty("user.name"),
                "Inputs: REPORT_YEAR = '2026', REPORT_MONTH = '10', COMPANIES = '01,02', ACCOUNT_NAME = (hidden)",
                "REPORT_YEAR = 2026 (input)", "YTD_THROUGH = '10/2026' (derived)", "YTD_END = 2026-10-31 (derived)",
                "COMPANIES = ['01', '02'] (input)", "ACCOUNT_NAME = (hidden) (input)", "LAST_PREMIUM_MONTH = 2026-11-01 (lookup)",
                "Lookup LAST_PREMIUM_MONTH: running sql/last.sql on POLICY_DB (jdbc:h2:mem:policy), at most 300 s",
                "SELECT MAX(premium_month) FROM premium WHERE premium_month > :YTD_START",
                "Dataset dwp: running sql/all7-dwp.sql on POLICY_DB",
                "With COMPANIES = ['01', '02'], ACCOUNT_NAME = (hidden), YTD_START = 2026-01-01, YTD_END = 2026-10-31",
                "SUM(standard_premium)         AS WRITTEN_PREMIUM",
                "Dataset dwp: 2 rows in ", "Columns: COMPANY_CD, WRITTEN_PREMIUM, DIA_RATE",
                "Writing quicksolver_all7_ytd_202610.xlsx from template templates/quicksolver-all7-ytd.xlsx to destination FINANCE_REPORTS")) {
            assertTrue(console.getOut().contains(detail), detail + " is not on the console: " + console.getOut());
            assertTrue(log().stream().anyMatch(line -> line.at("/message").asString().contains(detail)), detail + " is not in the log file");
        }
        assertSecretIsHidden(console);
    }

    @Test
    void aFailedQueryIsInTheLogWithItsValues(CapturedOutput console) throws Exception {
        writeSql("all7-dwp.sql", "SELECT nothing FROM premium WHERE company_cd = :ACCOUNT_NAME AND premium_month >= :YTD_START");
        assertExit(REPORT_FAILURE, runAll7(COMPANIES, ACCOUNT_NAME));
        assertOut(console, "With ACCOUNT_NAME = (hidden), YTD_START = 2026-01-01");
        assertOut(console, "SELECT nothing FROM premium");
        assertSecretIsHidden(console);
    }

    @ParameterizedTest
    @CsvSource({
            "--ACCOUNT_NAME=S3CRET!,  ACCOUNT_NAME: its value is not valid (hidden",
            "--ACCOUNT_NAMES=S3CRET,  ACCOUNT_NAMES = (hidden",
            "ACCOUNT_NAME=S3CRET,     Argument 5 (ACCOUNT_NAME=…) is not in the form",
            "S3CRET,                  Argument 5 is not in the form",
            "--ACCOUNT NAME=S3CRET,   ACCOUNT NAME"})
    void aWrongSensitiveInputIsNotShownEither(String argument, String message, CapturedOutput console) throws Exception {
        assertExit(INVALID, runAll7(COMPANIES, argument));
        assertOut(console, message);
        assertSecretIsHidden(console);
    }

    @Test
    void aValueCannotForgeALogLine(CapturedOutput console) {
        runAll7("--COMPANIES=01\n2026-01-01 00:00:00 INFO  forged");
        assertFalse(console.getOut().lines().anyMatch(line -> line.startsWith("2026-01-01 00:00:00")), console.getOut());
    }

    @Test
    void anOrderIdCannotForgeALogLine(CapturedOutput console) {
        assertExit(INVALID, runAll7(COMPANIES, "--CONTROLM_ORDER_ID=0A1B2\n2026-01-01 00:00:00 INFO  forged"));
        assertOut(console, "CONTROLM_ORDER_ID may only contain letters, digits, _ and -");
        assertFalse(console.getOut().lines().anyMatch(line -> line.startsWith("2026-01-01 00:00:00")), console.getOut());
    }

    @Test
    void theConsoleShowsTheRunsIdsOnEveryLine(CapturedOutput console) {
        assertExit(SUCCESS, runAll7(COMPANIES, "--CONTROLM_ORDER_ID=" + ORDER_ID));
        List<String> lines = console.getOut().lines().filter(line -> line.matches(LOG_LINE)).toList();
        assertFalse(lines.isEmpty(), console.getOut());
        Matcher trace = Pattern.compile("trace ID (" + TRACE_ID + ")").matcher(console.getOut());
        assertTrue(trace.find(), console.getOut());
        for (String line : lines) {
            for (String id : List.of("report.id=" + ALL7_YTD, "controlm.order_id=" + ORDER_ID, "trace.id=" + trace.group(1))) {
                assertTrue(line.contains(id), id + " is missing in: " + line);
            }
            assertTrue(line.matches(".*span\\.id=[0-9a-f]{16}.*"), line);
        }
        assertTrue(lines.stream().anyMatch(line -> line.contains("report.step=query dwp")), console.getOut());
    }

    /** Asserts that the secret is neither on the console nor in the log file. */
    private void assertSecretIsHidden(CapturedOutput console) throws Exception {
        assertFalse(console.getAll().contains(SECRET), "on the console: " + console.getAll());
        assertFalse(log().toString().contains(SECRET), "in the log file");
    }
}
