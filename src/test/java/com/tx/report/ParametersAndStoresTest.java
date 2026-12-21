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

import static com.tx.report.run.ExitCode.SUCCESS;
import static com.tx.report.run.ExitCode.REPORT_FAILURE;
import static com.tx.report.run.ExitCode.INVALID;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Tests the All7 YTD report with list, server and lookup parameters, defined in YAML files and in database tables. */
class ParametersAndStoresTest extends EngineFixture {

    private static final String REPORT_ID = "QUICKSOLVER_ALL7_COMPANIES";

    private static final String REPORT = """
            formatVersion: 1
            reportId: QUICKSOLVER_ALL7_COMPANIES
            owner: finance-reports
            database:
              datasource: POLICY_DB
            parameters:
              - { name: COMPANIES,     type: String,        source: input, required: true, multiple: true }
              - { name: COMPANY_CD,    type: String,        source: environment }
              - { name: RUN_TIMESTAMP, type: LocalDateTime, source: system }
              - { name: YTD_START,     type: LocalDate,     source: lookup, query: ../sql/ytd-start.sql }
              - { name: YTD_END,       type: LocalDate,     source: derived, expression: "monthEnd(2026, 10)" }
              - { name: YTD_THROUGH,   type: String,        source: derived, expression: "format(YTD_END, 'MM/yyyy')" }
              - { name: COMPANY_TEXT,  type: String,        source: derived, expression: "join(COMPANIES, '-')" }
            datasets:
              dwp:       { query: ../sql/all7-dwp-companies.sql }
              surcharge: { query: ../sql/all7-surcharge.sql }
            output:
              type: EXCEL
              template: ../templates/quicksolver-all7-ytd.xlsx
              fileName: "{COMPANY_TEXT}.xlsx"
            destination: { target: FINANCE_REPORTS }
            """;

    private static final String[] RUN = {"--REPORT_ID=" + REPORT_ID, "--COMPANIES=01,02,03"};
    private static final String FILE = "01-02-03.xlsx";
    /** From March, the first premium of company 02: only October's premium of company 01, and no surcharge of it. */
    private static final List<List<String>> FROM_MARCH = List.of(premium("01", "$50,000.50", "2.36"),
            premium("02", "$80,000.00", "2.38"), surcharge("02", "$595.50", "Audit surcharge"));

    @BeforeEach
    void addReport() throws Exception {
        writeReport(REPORT_ID, REPORT);
        writeSql("all7-dwp-companies.sql", DWP_QUERY.replace("WHERE ", "WHERE company_cd IN (:COMPANIES) AND "));
        writeSql("ytd-start.sql", "SELECT premium_month FROM premium WHERE company_cd = :COMPANY_CD");
        appendSettings("  parameters:\n    COMPANY_CD: \"02\"\n    REPORT_MONTH: \"10\"\n");
    }

    @Test
    void sqlInTheDefinitionGivesTheSameReport(CapturedOutput console) throws Exception {
        String lookup = "source: lookup, query: ../sql/ytd-start.sql }";
        String dataset = "dwp:       { query: ../sql/all7-dwp-companies.sql }\n";
        String sql = Files.readString(home.resolve(SQL + "all7-dwp-companies.sql"));
        writeReport(REPORT_ID, REPORT
                .replace(lookup, "source: lookup, sql: \"SELECT premium_month FROM premium WHERE company_cd = :COMPANY_CD\" }")
                .replace(dataset, "dwp:\n    sql: |\n      -- premiums\n" + sql.indent(6)));
        Files.delete(home.resolve(SQL + "ytd-start.sql"));
        Files.delete(home.resolve(SQL + "all7-dwp-companies.sql"));

        assertExit(SUCCESS, run(RUN));
        assertEquals(FROM_MARCH, dataRows(FILE));
        assertOut(console, "sql in the definition");
    }

    @Test
    void lookupsWithTheSameSqlRunItOnce(CapturedOutput console) throws Exception {
        String sql = "sql: \"SELECT MIN(premium_month) AS YTD_START, MAX(premium_month) AS LAST_MONTH FROM premium\" }\n";
        writeReport(REPORT_ID, REPORT.replace("query: ../sql/ytd-start.sql }\n",
                sql + "  - { name: LAST_MONTH, type: LocalDate, source: lookup, " + sql));
        assertExit(SUCCESS, run(RUN));
        assertOut(console, "Lookup YTD_START, LAST_MONTH: running sql in the definition");
    }

    @Test
    void bothStoresGiveTheSameReport() throws Exception {
        assertExit(SUCCESS, run(RUN));
        List<List<String>> fromYaml = rows(FILE);
        assertEquals(FROM_MARCH, dataRows(FILE));

        moveToDatabase();
        assertExit(SUCCESS, run(RUN));
        List<List<String>> fromDatabase = rows(FILE);
        assertEquals(FROM_MARCH, dataRows(FILE));
        assertEquals(fromYaml.size(), fromDatabase.size());
        assertExit(SUCCESS, checkConfig());
    }

    @Test
    void aSettingWithAnUnderscoreIsFound() throws Exception {
        writeReport(REPORT_ID, REPORT
                .replace("  - { name: YTD_END,", "  - { name: REPORT_MONTH, type: Integer, source: environment }\n  - { name: YTD_END,")
                .replace("monthEnd(2026, 10)", "monthEnd(2026, REPORT_MONTH)"));
        assertExit(SUCCESS, run(RUN));
        assertEquals(FROM_MARCH, dataRows(FILE));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "DELETE FROM premium WHERE company_cd = '02'                       | sql/ytd-start.sql must give one row, but gave none",
            "INSERT INTO premium VALUES ('02', '2026-04-01', 1, 2.38)          | sql/ytd-start.sql must give one row, but gave several",
            "UPDATE premium SET premium_month = NULL WHERE company_cd = '02'   | gave no value (NULL)"})
    void aLookupMustFindExactlyOneValue(String change, String message, CapturedOutput console) throws Exception {
        execute(change);
        assertExit(INVALID, run(RUN));
        assertOut(console, message);
        assertNoReport();
    }

    @Test
    void aLookupWithOneColumnNeedsNoColumnName() throws Exception {
        writeSql("ytd-start.sql", "SELECT MAX(premium_month) FROM premium WHERE company_cd = :COMPANY_CD");
        assertExit(SUCCESS, run(RUN));
        assertEquals(FROM_MARCH, dataRows(FILE));
    }

    @Test
    void oneQueryFillsSeveralParametersAndRunsOnce(CapturedOutput console) throws Exception {
        writeReport(REPORT_ID, REPORT.replace(
                "  - { name: YTD_END,       type: LocalDate,     source: derived, expression: \"monthEnd(2026, 10)\" }",
                "  - { name: YTD_END,       type: LocalDate,     source: lookup, query: ../sql/ytd-start.sql }\n"
                        + "  - { name: SECRET,        type: String,        source: lookup, query: ../sql/ytd-start.sql, sensitive: true }"));
        writeSql("ytd-start.sql", """
                SELECT premium_month AS ytd_start, DATEADD(DAY, 244, premium_month) AS YTD_END, CONCAT(company_cd, 'x9') AS Secret,
                       company_cd
                FROM   premium WHERE company_cd = :COMPANY_CD""");
        assertExit(SUCCESS, run(RUN));
        String out = console.getOut();
        assertEquals(FROM_MARCH, dataRows(FILE));
        assertTrue(out.contains("YTD_START = 2026-03-01 (lookup)"), out);
        assertTrue(out.contains("YTD_END = 2026-10-31 (lookup)"), out);
        assertTrue(out.contains("SECRET = (hidden) (lookup)"), out);
        assertFalse(out.contains("02x9"), out);
        assertEquals(1, out.split("running sql/ytd-start.sql", -1).length - 1, out);
        assertTrue(out.contains("Lookup YTD_START, YTD_END, SECRET: running sql/ytd-start.sql"), out);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "SELECT company_cd, premium_month FROM premium WHERE company_cd = '02' | sql/ytd-start.sql gives the columns COMPANY_CD, PREMIUM_MONTH, but none is called YTD_START",
            "SELECT premium_month AS ytd_start, company_cd AS YTD_START FROM premium WHERE company_cd = '02' | sql/ytd-start.sql gives the column YTD_START twice",
            "SELECT NULL AS YTD_START, company_cd FROM premium WHERE company_cd = '02' | sql/ytd-start.sql gave no value (NULL)"})
    void aLookupWithSeveralColumnsNeedsOneNamedLikeIt(String query, String message, CapturedOutput console) throws Exception {
        writeSql("ytd-start.sql", query);
        assertExit(INVALID, run(RUN));
        assertOut(console, message);
        assertNoReport();
    }

    @Test
    void aFailedLookupQueryGivesExitCode2(CapturedOutput console) throws Exception {
        execute("DROP TABLE premium");
        assertExit(REPORT_FAILURE, run(RUN));
        assertOut(console, "The query of lookup YTD_START failed");
    }

    /** Moves the definitions into database tables and deletes the folder, so nothing can still come from files. */
    private void moveToDatabase() throws Exception {
        for (String table : DatabaseStores.TABLES.split(";\n")) {
            execute(table);
        }
        execute("INSERT INTO report VALUES ('" + REPORT_ID + "', 'finance-reports', 'POLICY_DB', 'templates/" + TEMPLATE
                + "', '{COMPANY_TEXT}.xlsx', 'FINANCE_REPORTS')");
        execute("""
                INSERT INTO report_parameter VALUES
                  ('%1$s', 1, 'COMPANIES',     'STRING',          'INPUT',       TRUE,  TRUE,  NULL, NULL, NULL),
                  ('%1$s', 2, 'COMPANY_CD',    'STRING',          'ENVIRONMENT', FALSE, FALSE, NULL, NULL, NULL),
                  ('%1$s', 3, 'RUN_TIMESTAMP', 'LOCAL_DATE_TIME', 'SYSTEM',      FALSE, FALSE, NULL, NULL, NULL),
                  ('%1$s', 4, 'YTD_START',     'LOCAL_DATE',      'LOOKUP',      FALSE, FALSE, NULL, NULL, 'sql/ytd-start.sql'),
                  ('%1$s', 5, 'YTD_END',       'LOCAL_DATE',      'DERIVED',     FALSE, FALSE, NULL, 'monthEnd(2026, 10)', NULL),
                  ('%1$s', 6, 'YTD_THROUGH',   'STRING',          'DERIVED',     FALSE, FALSE, NULL, 'format(YTD_END, ''MM/yyyy'')', NULL),
                  ('%1$s', 7, 'COMPANY_TEXT',  'STRING',          'DERIVED',     FALSE, FALSE, NULL, 'join(COMPANIES, ''-'')', NULL)"""
                .formatted(REPORT_ID));
        execute("INSERT INTO report_dataset VALUES ('" + REPORT_ID + "', 1, 'dwp', 'sql/all7-dwp-companies.sql'), ('"
                + REPORT_ID + "', 2, 'surcharge', 'sql/all7-surcharge.sql')");
        Path definitions = home.resolve("definitions");
        for (String name : List.of("sql/all7-dwp-companies.sql", "sql/all7-surcharge.sql", "sql/ytd-start.sql",
                "templates/" + TEMPLATE)) {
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
