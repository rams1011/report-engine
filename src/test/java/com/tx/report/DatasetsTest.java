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

/** A report of several datasets: two lists that form one table, and a total in the heading. */
public class DatasetsTest extends EngineFixture {

    private static final String OTHER_DATABASE = "jdbc:h2:mem:fees;MODE=MSSQLServer";
    private static final String FEES_DB = "FEES_DB";
    private static final String MANY = "MANY";
    private static final String MANY_FILE = "many.xlsx";
    private static final String RUN = "--REPORT_ID=" + MANY;

    private static final String REPORT = """
            formatVersion: 1
            reportId: MANY
            owner: finance
            database:
              datasource: SALES_DB
            datasets:
              totals: { query: ../sql/totals.sql, shape: row }
              sales:  { query: ../sql/sales.sql }
              fees:   { query: ../sql/fees.sql, datasource: FEES_DB }
            output:
              type: TEMPLATE
              template: ../templates/sales.xlsx
              fileName: many.xlsx
            destination: { target: SALES_REPORTS }
            """;

    private Connection fees;

    @BeforeEach
    void addReport() throws Exception {
        writeReport(MANY, REPORT);
        Files.delete(home.resolve("definitions/reports/" + SALES_QTR + ".yaml"));
        writeSql("totals.sql", "SELECT SUM(amount) AS AMOUNT, COUNT(*) AS N FROM sale");
        writeSql("sales.sql", "SELECT item AS ITEM, amount AS AMOUNT FROM sale WHERE amount > 1 ORDER BY item");
        writeSql("fees.sql", "SELECT reason AS WHY, fee AS FEE FROM fee ORDER BY fee DESC");
        appendSettings("    " + FEES_DB + ":\n      url: \"" + OTHER_DATABASE + "\"\n");
        template(new String[][] {
                {"Total {{totals.AMOUNT}}"},
                {"{{#each sales}}"}, {"{{sales.ITEM}}", "{{sales.AMOUNT}}"}, {"{{/each}}"},
                {"{{#each fees}}"}, {"{{fees.WHY}}", "{{fees.FEE}}"}, {"{{/each}}"},
                {"{{#unless fees}}"}, {"No fees"}, {"{{/unless}}"}});
        fees = DriverManager.getConnection(OTHER_DATABASE);
        fees("CREATE TABLE fee(reason VARCHAR(20), fee INT)");
        fees("INSERT INTO fee VALUES ('Audit', 5), ('Late', 9)");
    }

    @AfterEach
    void closeFees() throws Exception {
        fees.close();
    }

    @Test
    void datasetsFromTwoDatabasesFormOneTable() throws Exception {
        assertExit(SUCCESS, run(RUN));
        assertEquals(List.of(List.of("Total 723.50"), List.of("Laptop", "700"), List.of("Mouse", "20.5"),
                List.of("Late", "9"), List.of("Audit", "5")), rows(MANY_FILE));
        assertExit(SUCCESS, checkConfig());
    }

    @Test
    void anEmptyDatasetShowsTheTemplatesMessage() throws Exception {
        fees("DELETE FROM fee");
        assertExit(SUCCESS, run(RUN));
        assertEquals(List.of("No fees"), rows(MANY_FILE).get(3));
    }

    @Test
    void anUnknownDataSourceIsFoundBeforeAnyQueryRuns(CapturedOutput console) throws Exception {
        writeReport(MANY, REPORT.replace(FEES_DB, "OTHER_DB"));
        assertExit(INVALID, run(RUN));
        assertOut(console, "This server has no data source OTHER_DB");
        assertFalse(console.getOut().contains("Dataset totals"), console.getOut());
    }

    @ParameterizedTest
    @CsvSource({"WHERE 1 = 0, but gave none", "'', but gave several"})
    void aSingleRowMustBeExactlyOne(String where, String message, CapturedOutput console) throws Exception {
        writeSql("totals.sql", "SELECT amount AS AMOUNT FROM sale " + where);
        assertExit(REPORT_FAILURE, run(RUN));
        assertOut(console, "Dataset totals must give one row (shape: row), " + message);
        assertNoReport();
    }

    /** Two sales and two fees; the total does not count. */
    @Test
    void theRowLimitCountsAllListsTogether(CapturedOutput console) throws Exception {
        maxRows(4);
        assertExit(SUCCESS, run(RUN));
        Files.delete(home.resolve(OUTPUT).resolve(MANY_FILE));
        maxRows(3);
        assertExit(REPORT_FAILURE, run(RUN));
        assertOut(console, "The report has more than 3 rows (output.maxRows), reached in dataset fees");
        maxRows(2);
        assertExit(REPORT_FAILURE, run(RUN));
        assertEquals(List.of(), reports(), "a report is never cut short");
    }

    @ParameterizedTest
    @CsvSource({"PRODUCE, SUCCESS, 1, the file is written without it", "SKIP, SUCCESS, 0, no file was written",
            "FAIL, REPORT_FAILURE, 0, output.whenEmpty is FAIL"})
    void theDefinitionDecidesWhatHappensWithoutData(String whenEmpty, ExitCode exitCode, int files, String message,
                                                    CapturedOutput console) throws Exception {
        writeReport(MANY, REPORT.replace("type: TEMPLATE", "type: TEMPLATE\n  whenEmpty: " + whenEmpty));
        execute("DELETE FROM sale");
        assertExit(SUCCESS, run(RUN), "there are still fees");
        Files.delete(home.resolve(OUTPUT).resolve(MANY_FILE));

        fees("DELETE FROM fee");
        assertExit(exitCode, run(RUN));
        assertEquals(files, reports().size());
        assertOut(console, message);
    }

    /** Another connection adds a sale between the first and the last query of the run. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aSnapshotHidesChangesDuringTheRun(boolean snapshot) throws Exception {
        execute("CREATE ALIAS sell FOR \"com.tx.report.DatasetsTest.sell\"");
        writeSql("sell.sql", "SELECT sell() AS SOLD");
        writeReport(MANY, REPORT.replace("datasets:", """
                parameters:
                  - { name: FIRST, type: Integer, source: lookup, query: ../sql/first.sql }
                datasets:
                  change: { query: ../sql/sell.sql, shape: row }""").replace(DATASOURCE, DATASOURCE + "  snapshot: " + snapshot + "\n"));
        writeSql("first.sql", "SELECT COUNT(*) FROM sale");
        template(new String[][] {{"{{FIRST}} then {{totals.N}}"}});

        assertExit(SUCCESS, run(RUN));
        assertEquals(List.of(List.of(snapshot ? "5 then 5" : "5 then 6")), rows(MANY_FILE));
    }

    @Test
    void anUnreachableDatabaseIsTemporaryWithASnapshotToo() throws Exception {
        writeReport(MANY, REPORT.replace(DATASOURCE, DATASOURCE + "  snapshot: true\n"));
        settings(UNREACHABLE_DATABASE);
        assertExit(TEMPORARY_FAILURE, run(RUN));
    }

    /** Called by the database. */
    public static int sell() throws SQLException {
        try (Connection other = DriverManager.getConnection(DATABASE); Statement statement = other.createStatement()) {
            return statement.executeUpdate("INSERT INTO sale VALUES ('Late sale', 50, '007', '2025-12-01')");
        }
    }

    private void maxRows(int rows) throws Exception {
        writeReport(MANY, REPORT.replace("type: TEMPLATE", "type: TEMPLATE\n  maxRows: " + rows));
    }

    private void fees(String sql) throws SQLException {
        execute(fees, sql);
    }
}
