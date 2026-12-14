package com.tx.report;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.util.FileSystemUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A report with a list, a server's value and a lookup, defined in YAML files and in database tables. */
class ParametersAndStoresTest extends EngineFixture {

    private static final String REPORT = """
            formatVersion: 1
            reportId: SALES_OPEN
            owner: finance
            datasource: SALES_DB
            parameters:
              - { name: ITEMS,        type: String,    source: input, required: true, multiple: true }
              - { name: REGION,       type: String,    source: environment }
              - { name: PERIOD_START, type: LocalDate, source: lookup, query: ../sql/open-period.sql }
              - { name: PERIOD_END,   type: LocalDate, source: derived, expression: "quarterEnd(2025, 4)" }
              - { name: ITEM_TEXT,    type: String,    source: derived, expression: "join(ITEMS, '-')" }
            datasets:
              sales: { query: ../sql/items.sql }
            output:
              type: TEMPLATE
              template: ../templates/sales.xlsx
              fileName: "{ITEM_TEXT}.xlsx"
            destination: { target: SALES_REPORTS }
            """;

    private static final String[] RUN = {"--REPORT_ID=SALES_OPEN", "--ITEMS=Laptop,Mouse,Too early"};

    @BeforeEach
    void addReport() throws Exception {
        write("definitions/reports/SALES_OPEN.yaml", REPORT);
        write("definitions/sql/items.sql", QUERY.replace("WHERE ", "WHERE item IN (:ITEMS) AND"));
        write("definitions/sql/open-period.sql", "SELECT starts_on FROM period WHERE region = :REGION");
        write("config/application.yaml", Files.readString(home.resolve("config/application.yaml"))
                + "  parameters:\n    REGION: \"007\"\n    OTHER_VALUE: \"1\"\n");
        execute("CREATE TABLE period(region VARCHAR(3), starts_on DATE)");
        execute("INSERT INTO period VALUES ('007', '2025-10-01')");
    }

    @Test
    void bothStoresGiveTheSameReport() throws Exception {
        assertEquals(0, run(RUN));
        List<List<String>> fromYaml = rows("Laptop-Mouse-Too early.xlsx");
        assertEquals(List.of(List.of("Laptop", "700"), List.of("Mouse", "20.5")), fromYaml.subList(2, 4));
        assertEquals(4, fromYaml.size());

        moveToDatabase();
        assertEquals(0, run(RUN));
        assertEquals(fromYaml, rows("Laptop-Mouse-Too early.xlsx"));
        assertEquals(0, run("--CHECK_CONFIG=true"));
    }

    @Test
    void aSettingWithAnUnderscoreIsFound() throws Exception {
        write("definitions/reports/SALES_OPEN.yaml", REPORT.replace("datasets:",
                "  - { name: OTHER_VALUE, type: Integer, source: environment }\ndatasets:"));
        assertEquals(0, run(RUN));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "DELETE FROM period                                   | sql/open-period.sql must give one row, but gave none",
            "INSERT INTO period VALUES ('007', '2025-11-01')      | sql/open-period.sql must give one row, but gave several",
            "UPDATE period SET starts_on = NULL                   | gave no value (NULL)"})
    void aLookupMustFindExactlyOneValue(String change, String message, CapturedOutput console) throws Exception {
        execute(change);
        assertEquals(3, run(RUN));
        assertTrue(console.getOut().contains(message), console.getOut());
        assertEquals(List.of(), files("output"));
    }

    @Test
    void aLookupWithOneColumnNeedsNoColumnName() throws Exception {
        write("definitions/sql/open-period.sql", "SELECT MAX(starts_on) FROM period WHERE region = :REGION");
        assertEquals(0, run(RUN));
    }

    @Test
    void oneQueryFillsSeveralParametersAndRunsOnce(CapturedOutput console) throws Exception {
        write("definitions/reports/SALES_OPEN.yaml", REPORT.replace(
                "  - { name: PERIOD_END,   type: LocalDate, source: derived, expression: \"quarterEnd(2025, 4)\" }",
                "  - { name: PERIOD_END,   type: LocalDate, source: lookup, query: ../sql/open-period.sql }\n"
                        + "  - { name: SECRET,       type: String,    source: lookup, query: ../sql/open-period.sql, sensitive: true }"));
        write("definitions/sql/open-period.sql", """
                SELECT starts_on AS period_start, DATEADD(DAY, 91, starts_on) AS PERIOD_END, CONCAT(region, 'x9') AS Secret, region
                FROM   period WHERE region = :REGION""");
        assertEquals(0, run(RUN));
        String out = console.getOut();
        assertEquals(List.of(List.of("Laptop", "700"), List.of("Mouse", "20.5")), rows("Laptop-Mouse-Too early.xlsx").subList(2, 4));
        assertTrue(out.contains("PERIOD_START = 2025-10-01 (lookup)"), out);
        assertTrue(out.contains("PERIOD_END = 2025-12-31 (lookup)"), out);
        assertTrue(out.contains("SECRET = (hidden) (lookup)"), out);
        assertFalse(out.contains("007x9"), out);
        assertEquals(1, out.split("running sql/open-period.sql", -1).length - 1, out);
        assertTrue(out.contains("Lookup PERIOD_START, PERIOD_END, SECRET: running sql/open-period.sql"), out);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "SELECT region, starts_on FROM period                    | sql/open-period.sql gives the columns REGION, STARTS_ON, but none is called PERIOD_START",
            "SELECT starts_on AS period_start, region AS PERIOD_START FROM period | sql/open-period.sql gives the column PERIOD_START twice",
            "SELECT NULL AS PERIOD_START, region FROM period         | sql/open-period.sql gave no value (NULL)"})
    void aLookupWithSeveralColumnsNeedsOneNamedLikeIt(String query, String message, CapturedOutput console) throws Exception {
        write("definitions/sql/open-period.sql", query);
        assertEquals(3, run(RUN));
        assertTrue(console.getOut().contains(message), console.getOut());
        assertEquals(List.of(), files("output"));
    }

    @Test
    void aFailedLookupQueryGivesExitCode2(CapturedOutput console) throws Exception {
        execute("DROP TABLE period");
        assertEquals(2, run(RUN));
        assertTrue(console.getOut().contains("The query of lookup PERIOD_START failed"), console.getOut());
    }

    /** The definitions folder is deleted, so nothing can still come from files. */
    private void moveToDatabase() throws Exception {
        for (String table : DatabaseStores.TABLES.split(";\n")) {
            execute(table);
        }
        execute("INSERT INTO report VALUES ('SALES_OPEN', 'finance', 'SALES_DB', 'templates/sales.xlsx', '{ITEM_TEXT}.xlsx', 'SALES_REPORTS')");
        execute("""
                INSERT INTO report_parameter VALUES
                  ('SALES_OPEN', 1, 'ITEMS',        'STRING',     'INPUT',       TRUE,  TRUE,  NULL, NULL, NULL),
                  ('SALES_OPEN', 2, 'REGION',       'STRING',     'ENVIRONMENT', FALSE, FALSE, NULL, NULL, NULL),
                  ('SALES_OPEN', 3, 'PERIOD_START', 'LOCAL_DATE', 'LOOKUP',      FALSE, FALSE, NULL, NULL, 'sql/open-period.sql'),
                  ('SALES_OPEN', 4, 'PERIOD_END',   'LOCAL_DATE', 'DERIVED',     FALSE, FALSE, NULL, 'quarterEnd(2025, 4)', NULL),
                  ('SALES_OPEN', 5, 'ITEM_TEXT',    'STRING',     'DERIVED',     FALSE, FALSE, NULL, 'join(ITEMS, ''-'')', NULL)""");
        execute("INSERT INTO report_dataset VALUES ('SALES_OPEN', 1, 'sales', 'sql/items.sql')");
        Path definitions = home.resolve("definitions");
        for (String name : List.of("sql/items.sql", "sql/open-period.sql", "templates/sales.xlsx")) {
            try (PreparedStatement insert = database.prepareStatement("INSERT INTO report_resource VALUES (?, ?)")) {
                insert.setString(1, name);
                insert.setBytes(2, Files.readAllBytes(definitions.resolve(name)));
                insert.executeUpdate();
            }
        }
        FileSystemUtils.deleteRecursively(definitions);
        write("config/application.yaml", Files.readString(home.resolve("config/application.yaml"))
                .replace("  definitions-folder: ${report.home}/definitions", "  definition-store: database\n  resource-store: database"));
    }
}
