package com.tx.report;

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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A report of several datasets: two lists that form one table, and a total in the heading. */
public class DatasetsTest extends EngineFixture {

    private static final String OTHER_DATABASE = "jdbc:h2:mem:fees;MODE=MSSQLServer";

    private static final String REPORT = """
            formatVersion: 1
            reportId: MANY
            owner: finance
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
        write("definitions/reports/MANY.yaml", REPORT);
        Files.delete(home.resolve("definitions/reports/SALES_QTR.yaml"));
        write("definitions/sql/totals.sql", "SELECT SUM(amount) AS AMOUNT, COUNT(*) AS N FROM sale");
        write("definitions/sql/sales.sql", "SELECT item AS ITEM, amount AS AMOUNT FROM sale WHERE amount > 1 ORDER BY item");
        write("definitions/sql/fees.sql", "SELECT reason AS WHY, fee AS FEE FROM fee ORDER BY fee DESC");
        write("config/application.yaml", Files.readString(home.resolve("config/application.yaml"))
                + "    FEES_DB:\n      url: \"" + OTHER_DATABASE + "\"\n");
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
        assertEquals(0, run("--REPORT_ID=MANY"));
        assertEquals(List.of(List.of("Total 723.50"), List.of("Laptop", "700"), List.of("Mouse", "20.5"),
                List.of("Late", "9"), List.of("Audit", "5")), rows("many.xlsx"));
        assertEquals(0, run("--CHECK_CONFIG=true"));
    }

    @Test
    void anEmptyDatasetShowsTheTemplatesMessage() throws Exception {
        fees("DELETE FROM fee");
        assertEquals(0, run("--REPORT_ID=MANY"));
        assertEquals(List.of("No fees"), rows("many.xlsx").get(3));
    }

    @Test
    void anUnknownDataSourceIsFoundBeforeAnyQueryRuns(CapturedOutput console) throws Exception {
        write("definitions/reports/MANY.yaml", REPORT.replace("FEES_DB", "OTHER_DB"));
        assertEquals(3, run("--REPORT_ID=MANY"));
        assertTrue(console.getOut().contains("This server has no data source OTHER_DB"), console.getOut());
        assertFalse(console.getOut().contains("Dataset totals"), console.getOut());
    }

    @ParameterizedTest
    @CsvSource({"WHERE 1 = 0, but gave none", "'', but gave several"})
    void aSingleRowMustBeExactlyOne(String where, String message, CapturedOutput console) throws Exception {
        write("definitions/sql/totals.sql", "SELECT amount AS AMOUNT FROM sale " + where);
        assertEquals(2, run("--REPORT_ID=MANY"));
        assertTrue(console.getOut().contains("Dataset totals must give one row (shape: row), " + message), console.getOut());
        assertEquals(List.of(), files("output"));
    }

    /** Two sales and two fees; the total does not count. */
    @Test
    void theRowLimitCountsAllListsTogether(CapturedOutput console) throws Exception {
        maxRows(4);
        assertEquals(0, run("--REPORT_ID=MANY"));
        Files.delete(home.resolve("output/many.xlsx"));
        maxRows(3);
        assertEquals(2, run("--REPORT_ID=MANY"));
        assertTrue(console.getOut().contains("The report has more than 3 rows (output.maxRows), reached in dataset fees"), console.getOut());
        maxRows(2);
        assertEquals(2, run("--REPORT_ID=MANY"));
        assertEquals(List.of(), files("output"), "a report is never cut short");
    }

    @ParameterizedTest
    @CsvSource({"PRODUCE, 0, 1, the file is written without it", "SKIP, 0, 0, no file was written", "FAIL, 2, 0, output.whenEmpty is FAIL"})
    void theDefinitionDecidesWhatHappensWithoutData(String whenEmpty, int exitCode, int files, String message,
                                                    CapturedOutput console) throws Exception {
        write("definitions/reports/MANY.yaml", REPORT.replace("type: TEMPLATE", "type: TEMPLATE\n  whenEmpty: " + whenEmpty));
        execute("DELETE FROM sale");
        assertEquals(0, run("--REPORT_ID=MANY"), "there are still fees");
        Files.delete(home.resolve("output/many.xlsx"));

        fees("DELETE FROM fee");
        assertEquals(exitCode, run("--REPORT_ID=MANY"));
        assertEquals(files, files("output").size());
        assertTrue(console.getOut().contains(message), console.getOut());
    }

    /** Another connection adds a sale between the first and the last query of the run. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aSnapshotHidesChangesDuringTheRun(boolean snapshot) throws Exception {
        execute("CREATE ALIAS sell FOR \"com.tx.report.DatasetsTest.sell\"");
        write("definitions/sql/sell.sql", "SELECT sell() AS SOLD");
        write("definitions/reports/MANY.yaml", REPORT.replace("datasets:", """
                snapshot: %s
                parameters:
                  - { name: FIRST, type: Integer, source: lookup, query: ../sql/first.sql }
                datasets:
                  change: { query: ../sql/sell.sql, shape: row }""".formatted(snapshot)));
        write("definitions/sql/first.sql", "SELECT COUNT(*) FROM sale");
        template(new String[][] {{"{{FIRST}} then {{totals.N}}"}});

        assertEquals(0, run("--REPORT_ID=MANY"));
        assertEquals(List.of(List.of(snapshot ? "5 then 5" : "5 then 6")), rows("many.xlsx"));
    }

    @Test
    void anUnreachableDatabaseIsTemporaryWithASnapshotToo() throws Exception {
        write("definitions/reports/MANY.yaml", REPORT.replace("datasets:", "snapshot: true\ndatasets:"));
        settings("jdbc:h2:tcp://localhost:1/sales");
        assertEquals(1, run("--REPORT_ID=MANY"));
    }

    /** Called by the database. */
    public static int sell() throws SQLException {
        try (Connection other = DriverManager.getConnection(DATABASE); Statement statement = other.createStatement()) {
            return statement.executeUpdate("INSERT INTO sale VALUES ('Late sale', 50, '007', '2025-12-01')");
        }
    }

    private void maxRows(int rows) throws Exception {
        write("definitions/reports/MANY.yaml", REPORT.replace("type: TEMPLATE", "type: TEMPLATE\n  maxRows: " + rows));
    }

    private void fees(String sql) throws SQLException {
        try (Statement statement = fees.createStatement()) {
            statement.execute(sql);
        }
    }
}
