package com.tx.report;

import ch.qos.logback.classic.LoggerContext;
import com.tx.report.run.ExitCode;
import com.tx.template.excel.ExcelTemplateEngine;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.ss.util.CellReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Sets up the QuickSolver All7 YTD report with its settings, database and template, with helpers to run it and read
 * the result.
 */
@ExtendWith(OutputCaptureExtension.class)
abstract class EngineFixture {

    static final String DATABASE = "jdbc:h2:mem:policy;MODE=MSSQLServer";
    /** Nothing listens on this port, so a connection is refused. */
    static final String UNREACHABLE_DATABASE = "jdbc:h2:tcp://localhost:1/policy";

    static final String ALL7_YTD = "QUICKSOLVER_ALL7_YTD";
    static final String POLICY_DB = "POLICY_DB";
    static final String FINANCE_REPORTS = "FINANCE_REPORTS";
    /** The year and month of every run of the fixture's report, and the file that gives. */
    static final String[] ALL7_INPUTS = {"--REPORT_YEAR=2026", "--REPORT_MONTH=10"};
    static final String ALL7_FILE = "quicksolver_all7_ytd_202610.xlsx";

    static final String CHECK_CONFIG = "--CHECK_CONFIG=true";
    static final String ENVIRONMENT = TestSettings.ENVIRONMENT;
    /** The destination folder of the fixture's settings, below the home folder. */
    static final String OUTPUT = "output";
    /** A trace ID in the W3C format. */
    static final String TRACE_ID = "[0-9a-f]{32}";

    private static final String SETTINGS = "config/application.yaml";
    private static final String REPORTS = "definitions/reports/";
    static final String SQL = "definitions/sql/";
    static final String TEMPLATES = "definitions/templates/";
    /** The template, as in the demo; its copy for the tests is in src/test/resources/templates. */
    static final String TEMPLATE = "quicksolver-all7-ytd.xlsx";
    static final String CSV_TEMPLATE = "quicksolver-all7-ytd.csv.tmpl";
    private static final String YAML = ".yaml";

    /** The data source line of the definitions; a test adds database settings below it. */
    static final String DATASOURCE = "  datasource: " + POLICY_DB + "\n";

    static final String DEFINITION = """
            formatVersion: 1
            reportId: QUICKSOLVER_ALL7_YTD
            owner: finance-reports
            database:
              datasource: POLICY_DB
            parameters:
              - { name: REPORT_YEAR,   type: Integer,       source: input,   required: true, min: 2000, max: 2100 }
              - { name: REPORT_MONTH,  type: Integer,       source: input,   required: true, min: 1, max: 12 }
              - { name: RUN_TIMESTAMP, type: LocalDateTime, source: system }
              - { name: YTD_START,     type: LocalDate,     source: derived, expression: "yearStart(REPORT_YEAR)" }
              - { name: YTD_END,       type: LocalDate,     source: derived, expression: "monthEnd(REPORT_YEAR, REPORT_MONTH)" }
              - { name: YTD_THROUGH,   type: String,        source: derived, expression: "format(YTD_END, 'MM/yyyy')" }
            datasets:
              dwp:       { query: ../sql/all7-dwp.sql }
              surcharge: { query: ../sql/all7-surcharge.sql }
            output:
              type: EXCEL
              template: ../templates/quicksolver-all7-ytd.xlsx
              fileName: "quicksolver_all7_ytd_{REPORT_YEAR}{REPORT_MONTH:00}.xlsx"
              textFormats: { date: MM/dd/yyyy, dateTime: "MM/dd/yyyy hh:mm:ss a", time: "HH:mm:ss" }
            destination: { target: FINANCE_REPORTS }
            """;

    /** Premiums by company for the year to date, as in the demo. */
    static final String DWP_QUERY = """
            -- saved by SQL Server tools with a byte-order mark
            SELECT company_cd                    AS COMPANY_CD,
                   SUM(standard_premium)         AS WRITTEN_PREMIUM,
                   CAST(dia_rate AS VARCHAR(10)) AS DIA_RATE
            FROM   premium
            WHERE  premium_month BETWEEN :YTD_START AND :YTD_END
            GROUP  BY company_cd, dia_rate
            ORDER  BY company_cd
            """;

    static final String SURCHARGE_QUERY = """
            SELECT company_cd            AS CO_CODE,
                   SUM(surcharge_amount) AS SURCHARGE_AMT,
                   surcharge_desc        AS SURCHARGE_TEXT
            FROM   surcharge
            WHERE  surcharge_month BETWEEN :YTD_START AND :YTD_END
            GROUP  BY company_cd, surcharge_desc
            ORDER  BY SURCHARGE_AMT DESC
            """;

    /** The year's totals, for the trailer of the CSV template. */
    static final String TOTALS_QUERY = """
            SELECT COUNT(DISTINCT company_cd) AS COMPANIES,
                   SUM(standard_premium)      AS WRITTEN_PREMIUM
            FROM   premium
            WHERE  premium_month BETWEEN :YTD_START AND :YTD_END
            """;

    /** The heading of the template's table; the rows below it are the data. */
    static final List<String> HEADING = List.of("Company Code", "Account Name", "Standard Premium", "Effective DIA Rate",
            "Surcharge");

    @TempDir
    Path home;
    Connection database;

    @BeforeEach
    void setUp() throws Exception {
        write(SETTINGS, """
                report:
                  definitions-folder: ${report.home}/definitions
                  datasources:
                    %s:
                      url: "%s"
                """.formatted(POLICY_DB, DATABASE));
        environment(ENVIRONMENT, "${report.home}/" + OUTPUT);
        writeReport(ALL7_YTD, DEFINITION);
        writeSql("all7-dwp.sql", "\uFEFF" + DWP_QUERY);
        writeSql("all7-surcharge.sql", SURCHARGE_QUERY);
        writeSql("all7-dwp-totals.sql", TOTALS_QUERY);
        copyTemplate(TEMPLATE);
        copyTemplate(CSV_TEMPLATE);
        database = DriverManager.getConnection(DATABASE);
        execute("CREATE TABLE premium(company_cd VARCHAR(4), premium_month DATE, standard_premium DECIMAL(14,2), dia_rate DECIMAL(5,2))");
        execute("""
                INSERT INTO premium VALUES
                  ('01', '2026-01-01', 100000.00, 2.36), ('01', '2026-10-01', 50000.50, 2.36),
                  ('02', '2026-03-01', 80000.00, 2.38),
                  ('03', '2025-12-01', 1, 2.40), ('03', '2026-11-01', 1, 2.40)""");
        execute("CREATE TABLE surcharge(company_cd VARCHAR(4), surcharge_month DATE, surcharge_amount DECIMAL(14,2), surcharge_desc VARCHAR(200))");
        execute("""
                INSERT INTO surcharge VALUES
                  ('02', '2026-05-01', 595.50, 'Audit surcharge'), ('01', '2026-02-01', 1011.00, 'Late filing surcharge'),
                  ('01', '2026-11-01', 9, 'Too late')""");
        System.setProperty(ReportEngineApplication.HOME_PROPERTY, home.toString());
        serverEnvironment(ENVIRONMENT);
    }

    @AfterEach
    void tearDown() throws Exception {
        for (String property : List.of(ReportEngineApplication.HOME_PROPERTY, ReportEngineApplication.ENVIRONMENT_PROPERTY,
                ReportEngineApplication.LOGS_PROPERTY, "spring.profiles.active")) {
            System.clearProperty(property);
        }
        database.close();
        // In production the process ends here. Windows can't delete the folder while the log file is open.
        ((LoggerContext) LoggerFactory.getILoggerFactory()).stop();
    }

    /** Runs the engine as Control-M would and returns its exit code. */
    static int run(String... arguments) {
        return ReportEngineApplication.execute(arguments);
    }

    /** Runs a report for the fixture's year and month, with more arguments if given. */
    static int runReport(String reportId, String... more) {
        List<String> arguments = new ArrayList<>(List.of("--REPORT_ID=" + reportId));
        arguments.addAll(List.of(ALL7_INPUTS));
        arguments.addAll(List.of(more));
        return run(arguments.toArray(String[]::new));
    }

    /** Runs the fixture's report. */
    static int runAll7(String... more) {
        return runReport(ALL7_YTD, more);
    }

    /** Runs the configuration check, with more arguments if given. */
    static int checkConfig(String... more) {
        List<String> arguments = new ArrayList<>(List.of(CHECK_CONFIG));
        arguments.addAll(List.of(more));
        return run(arguments.toArray(String[]::new));
    }

    /** Asserts the exit code of a run. */
    static void assertExit(ExitCode expected, int actual) {
        assertEquals(expected.code(), actual, "exit code");
    }

    /** Asserts the exit code of a run, with a message. */
    static void assertExit(ExitCode expected, int actual, String message) {
        assertEquals(expected.code(), actual, message);
    }

    /** Asserts that each text is on standard output. */
    static void assertOut(CapturedOutput console, String... texts) {
        for (String text : texts) {
            assertTrue(console.getOut().contains(text), text + " is not in: " + console.getOut());
        }
    }

    /** Asserts that each text is on standard output or standard error. */
    static void assertConsole(CapturedOutput console, String... texts) {
        for (String text : texts) {
            assertTrue(console.getAll().contains(text), text + " is not in: " + console.getAll());
        }
    }

    /** Asserts that no report was written. */
    void assertNoReport() throws IOException {
        assertEquals(List.of(), reports(), "no report may be written");
    }

    /** Returns the files in the destination folder. */
    List<String> reports() throws IOException {
        return files(OUTPUT);
    }

    /** Points the fixture's data source at another address. */
    void settings(String url) throws IOException {
        write(SETTINGS, Files.readString(home.resolve(SETTINGS)).replace(DATABASE, url));
    }

    /** Makes the fixture's data source log in with this user name and password instead of integrated security. */
    void login(String username, String password) throws IOException {
        String url = "url: \"" + DATABASE + "\"\n";
        String settings = Files.readString(home.resolve(SETTINGS));
        assertTrue(settings.contains(url), "the fixture's data source is not in the settings");
        write(SETTINGS, settings.replace(url, url + "      username: \"" + username + "\"\n      password: \"" + password + "\"\n"));
    }

    /** Adds lines at the end of the settings of every environment, under {@code report:}. */
    void appendSettings(String lines) throws IOException {
        write(SETTINGS, Files.readString(home.resolve(SETTINGS)) + lines);
    }

    /** Writes the settings of an environment whose destination is {@code folder}. */
    void environment(String name, String folder) throws IOException {
        write("config/application-" + name + YAML,
                "report:\n  destinations:\n    " + FINANCE_REPORTS + ": { folder: \"" + folder + "\" }\n");
    }

    /** Sets the server's environment, as its REPORT_ENV would. */
    static void serverEnvironment(String name) {
        System.setProperty(ReportEngineApplication.ENVIRONMENT_PROPERTY, name);
    }

    /** Writes a report definition into the definitions folder. */
    void writeReport(String reportId, String definition) throws IOException {
        write(REPORTS + reportId + YAML, definition);
    }

    /** Writes a SQL file into the definitions folder. */
    void writeSql(String name, String sql) throws IOException {
        write(SQL + name, sql);
    }

    /** Writes a file below the home folder. */
    void write(String name, String content) throws IOException {
        Path file = home.resolve(name);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    /** Copies a template of src/test/resources/templates into the definitions. */
    void copyTemplate(String name) throws IOException {
        try (InputStream in = EngineFixture.class.getResourceAsStream("/templates/" + name)) {
            assertNotNull(in, "the test resources have no template " + name);
            Path file = home.resolve(TEMPLATES + name);
            Files.createDirectories(file.getParent());
            Files.copy(in, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** Changes cells of the Excel template, such as {@code A8} to {@code {{dwp.COMPANY}}}; empty text clears one. */
    void templateCells(String... referencesAndTexts) throws IOException {
        Path file = home.resolve(TEMPLATES + TEMPLATE);
        try (Workbook workbook = WorkbookFactory.create(Files.newInputStream(file))) {
            Sheet sheet = workbook.getSheetAt(0);
            for (int i = 0; i < referencesAndTexts.length; i += 2) {
                CellReference reference = new CellReference(referencesAndTexts[i]);
                Row row = sheet.getRow(reference.getRow()) == null ? sheet.createRow(reference.getRow())
                        : sheet.getRow(reference.getRow());
                Cell cell = row.getCell(reference.getCol(), Row.MissingCellPolicy.CREATE_NULL_AS_BLANK);
                if (referencesAndTexts[i + 1].isEmpty()) {
                    row.removeCell(cell);
                } else {
                    cell.setCellValue(referencesAndTexts[i + 1]);
                }
            }
            try (OutputStream out = Files.newOutputStream(file)) {
                workbook.write(out);
            }
        }
    }

    /** Runs SQL on the fixture's database. */
    void execute(String sql) throws SQLException {
        execute(database, sql);
    }

    /** Runs SQL on a connection. */
    static void execute(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    /** Returns every row of an Excel report's first sheet, as text. */
    List<List<String>> rows(String file) throws IOException {
        List<List<String>> rows = new ArrayList<>();
        try (Workbook workbook = WorkbookFactory.create(home.resolve(OUTPUT).resolve(file).toFile(), null, true)) {
            for (Row row : workbook.getSheetAt(0)) {
                List<String> cells = new ArrayList<>();
                row.forEach(cell -> cells.add(ExcelTemplateEngine.cellText(cell)));
                rows.add(cells);
            }
        }
        return rows;
    }

    /** Returns the rows below the template's heading; an empty cell is {@code ""}. */
    List<List<String>> dataRows(String file) throws IOException {
        List<List<String>> rows = rows(file);
        int heading = rows.indexOf(HEADING);
        assertTrue(heading >= 0, "no heading in " + rows);
        return rows.subList(heading + 1, rows.size()).stream()
                .map(row -> row.stream().map(cell -> cell == null ? "" : cell).toList()).toList();
    }

    /** Returns a premium's row as the file shows it, with the amount formatted, such as {@code $150,000.50}. */
    static List<String> premium(String company, String amount, String diaRate) {
        return List.of(company, "DWP", amount, diaRate, "");
    }

    /** Returns a surcharge's row as the file shows it. */
    static List<String> surcharge(String company, String amount, String text) {
        return List.of(company, "SURCHARGE", amount, "", text);
    }

    /** The table of the fixture's report: the premiums of the year to date, then the surcharges, largest first. */
    static final List<List<String>> ALL7_ROWS = List.of(premium("01", "$150,000.50", "2.36"), premium("02", "$80,000.00", "2.38"),
            surcharge("01", "$1,011.00", "Late filing surcharge"), surcharge("02", "$595.50", "Audit surcharge"));

    /** Returns the files in a folder below the home folder. */
    List<String> files(String folder) throws IOException {
        if (!Files.exists(home.resolve(folder))) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(home.resolve(folder))) {
            return files.map(file -> file.getFileName().toString()).sorted().toList();
        }
    }

    /** Returns every line of every log file; each must be JSON. */
    List<JsonNode> log() throws IOException {
        List<JsonNode> lines = new ArrayList<>();
        for (String file : files("logs")) {
            for (String line : Files.readAllLines(home.resolve("logs").resolve(file))) {
                lines.add(new JsonMapper().readTree(line));
            }
        }
        return lines;
    }
}
