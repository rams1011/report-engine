package com.tx.report;

import com.tx.report.run.ExitCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;

import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

import static com.tx.report.run.ExitCode.SUCCESS;
import static com.tx.report.run.ExitCode.TEMPORARY_FAILURE;
import static com.tx.report.run.ExitCode.REPORT_FAILURE;
import static com.tx.report.run.ExitCode.INVALID;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** Tests the All7 YTD report with several datasets from two databases, and a single-row total in the heading. */
public class DatasetsTest extends EngineFixture {

    private static final String SURCHARGE_DATABASE = "jdbc:h2:mem:surcharges;MODE=MSSQLServer";
    private static final String SURCHARGE_DB = "SURCHARGE_DB";
    private static final String DATASETS = """
            datasets:
              dwp:       { query: ../sql/all7-dwp.sql }
              surcharge: { query: ../sql/all7-surcharge.sql }
            """;

    private static final String REPORT = DEFINITION.replace(DATASETS, """
            datasets:
              totals:    { query: ../sql/all7-dwp-totals.sql, shape: row }
              dwp:       { query: ../sql/all7-dwp.sql }
              surcharge: { query: ../sql/all7-surcharge.sql, datasource: SURCHARGE_DB }
            """);

    private Connection surcharges;

    @BeforeEach
    void addDatasets() throws Exception {
        assertFalse(REPORT.equals(DEFINITION), "the fixture's datasets have changed");
        writeReport(ALL7_YTD, REPORT);
        appendSettings("    " + SURCHARGE_DB + ":\n      url: \"" + SURCHARGE_DATABASE + "\"\n");
        templateCells("A2", "Total {{totals.WRITTEN_PREMIUM}}");
        // The surcharges come from their own database only.
        execute("DELETE FROM surcharge");
        surcharges = DriverManager.getConnection(SURCHARGE_DATABASE);
        surcharges("CREATE TABLE surcharge(company_cd VARCHAR(4), surcharge_month DATE, surcharge_amount DECIMAL(14,2), surcharge_desc VARCHAR(200))");
        surcharges("INSERT INTO surcharge VALUES ('02', '2026-05-01', 595.50, 'Audit surcharge'), ('01', '2026-02-01', 1011.00, 'Late filing surcharge')");
    }

    @AfterEach
    void closeSurcharges() throws Exception {
        surcharges.close();
    }

    @Test
    void anExcelPlaceholderCanHaveItsOwnFormat() throws Exception {
        templateCells("A2", "Through {{YTD_END:dd/MM/yyyy}}, total {{totals.WRITTEN_PREMIUM:#,##0.00}}");
        assertExit(SUCCESS, runAll7());
        assertEquals(List.of("Through 31/10/2026, total 230,000.50"), rows(ALL7_FILE).get(1));
    }

    @Test
    void aFormatOnTextFailsTheRunWithItsCell(CapturedOutput console) throws Exception {
        templateCells("A2", "Through {{YTD_THROUGH:0.00}}");
        assertExit(REPORT_FAILURE, runAll7());
        assertOut(console, "NewSolutionData!A2, {{YTD_THROUGH:0.00}}: a format is only for numbers and dates");
        assertNoReport();
    }

    @Test
    void datasetsFromTwoDatabasesFormOneTable() throws Exception {
        assertExit(SUCCESS, runAll7());
        assertEquals(List.of("Total 230000.50"), rows(ALL7_FILE).get(1));
        assertEquals(ALL7_ROWS, dataRows(ALL7_FILE));
        assertExit(SUCCESS, checkConfig());
    }

    @Test
    void anEmptyDatasetShowsTheTemplatesMessage() throws Exception {
        surcharges("DELETE FROM surcharge");
        assertExit(SUCCESS, runAll7());
        assertEquals(List.of("", "No surcharges for YTD through 10/2026", "", "", ""), dataRows(ALL7_FILE).get(2));
    }

    @Test
    void anUnknownDataSourceIsFoundBeforeAnyQueryRuns(CapturedOutput console) throws Exception {
        writeReport(ALL7_YTD, REPORT.replace(SURCHARGE_DB, "OTHER_DB"));
        assertExit(INVALID, runAll7());
        assertOut(console, "This server has no data source OTHER_DB");
        assertFalse(console.getOut().contains("Dataset totals"), console.getOut());
    }

    @ParameterizedTest
    @CsvSource({"WHERE 1 = 0, but gave none", "'', but gave several"})
    void aSingleRowMustBeExactlyOne(String where, String message, CapturedOutput console) throws Exception {
        writeSql("all7-dwp-totals.sql", "SELECT standard_premium AS WRITTEN_PREMIUM FROM premium " + where);
        assertExit(REPORT_FAILURE, runAll7());
        assertOut(console, "Dataset totals must give one row (shape: row), " + message);
        assertNoReport();
    }

    @Test
    void theRowLimitCountsAllListsTogether(CapturedOutput console) throws Exception {
        // Two premiums and two surcharges; the total does not count.
        maxRows(4);
        assertExit(SUCCESS, runAll7());
        Files.delete(home.resolve(OUTPUT).resolve(ALL7_FILE));
        maxRows(3);
        assertExit(REPORT_FAILURE, runAll7());
        assertOut(console, "The report has more than 3 rows (output.maxRows), reached in dataset surcharge");
        maxRows(2);
        assertExit(REPORT_FAILURE, runAll7());
        assertEquals(List.of(), reports(), "a report is never cut short");
    }

    @ParameterizedTest
    @CsvSource({"PRODUCE, SUCCESS, 1, the file is written without it", "SKIP, SUCCESS, 0, no file was written",
            "FAIL, REPORT_FAILURE, 0, output.whenEmpty is FAIL"})
    void theDefinitionDecidesWhatHappensWithoutData(String whenEmpty, ExitCode exitCode, int files, String message,
                                                    CapturedOutput console) throws Exception {
        writeReport(ALL7_YTD, REPORT.replace("type: EXCEL", "type: EXCEL\n  whenEmpty: " + whenEmpty));
        execute("DELETE FROM premium");
        assertExit(SUCCESS, runAll7(), "there are still surcharges");
        Files.delete(home.resolve(OUTPUT).resolve(ALL7_FILE));

        surcharges("DELETE FROM surcharge");
        assertExit(exitCode, runAll7());
        assertEquals(files, reports().size());
        assertOut(console, message);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aSnapshotHidesChangesDuringTheRun(boolean snapshot) throws Exception {
        // Another connection adds a premium between the first and the last query of the run.
        execute("CREATE ALIAS add_premium FOR \"com.tx.report.DatasetsTest.addPremium\"");
        writeSql("add-premium.sql", "SELECT add_premium() AS ADDED");
        writeReport(ALL7_YTD, REPORT
                .replace("datasets:\n", "  - { name: PREMIUMS, type: Integer, source: lookup, query: ../sql/premiums.sql }\n"
                        + "datasets:\n  change:    { query: ../sql/add-premium.sql, shape: row }\n")
                .replace(DATASOURCE, DATASOURCE + "  snapshot: " + snapshot + "\n"));
        writeSql("premiums.sql", "SELECT COUNT(*) FROM premium");
        templateCells("A1", "{{PREMIUMS}} then {{totals.COMPANIES}}");

        assertExit(SUCCESS, runAll7());
        assertEquals(List.of(snapshot ? "5 then 2" : "5 then 3"), rows(ALL7_FILE).get(0));
    }

    @Test
    void anUnreachableDatabaseIsTemporaryWithASnapshotToo() throws Exception {
        writeReport(ALL7_YTD, REPORT.replace(DATASOURCE, DATASOURCE + "  snapshot: true\n"));
        settings(UNREACHABLE_DATABASE);
        assertExit(TEMPORARY_FAILURE, runAll7());
    }

    /** Adds a premium while a query runs; the database calls it. */
    public static int addPremium() throws SQLException {
        try (Connection other = DriverManager.getConnection(DATABASE); Statement statement = other.createStatement()) {
            return statement.executeUpdate("INSERT INTO premium VALUES ('04', '2026-06-01', 50, 2.40)");
        }
    }

    /** Writes the report with a row limit. */
    private void maxRows(int rows) throws Exception {
        writeReport(ALL7_YTD, REPORT.replace("type: EXCEL", "type: EXCEL\n  maxRows: " + rows));
    }

    /** Runs SQL on the surcharges database. */
    private void surcharges(String sql) throws SQLException {
        execute(surcharges, sql);
    }
}
