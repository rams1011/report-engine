package com.tx.report;

import ch.qos.logback.classic.LoggerContext;
import com.tx.report.run.ExitCode;
import com.tx.excel.template.ExcelTemplateEngine;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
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
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A small report with its settings, database and template, and helpers to run it and look at the result. */
@ExtendWith(OutputCaptureExtension.class)
abstract class EngineFixture {

    static final String DATABASE = "jdbc:h2:mem:sales;MODE=MSSQLServer";
    /** Nothing listens on this port, so a connection is refused. */
    static final String UNREACHABLE_DATABASE = "jdbc:h2:tcp://localhost:1/sales";

    static final String SALES_QTR = "SALES_QTR";
    static final String SALES_DB = "SALES_DB";
    static final String SALES_REPORTS = "SALES_REPORTS";
    /** The year and quarter of every run of the fixture's report, and the file that gives. */
    static final String[] SALES_INPUTS = {"--REPORT_YEAR=2025", "--REPORT_QUARTER=4"};
    static final String SALES_FILE = "sales_2025Q4.xlsx";

    static final String CHECK_CONFIG = "--CHECK_CONFIG=true";
    static final String ENVIRONMENT = TestSettings.ENVIRONMENT;
    /** The destination folder of the fixture's settings, below the home folder. */
    static final String OUTPUT = "output";
    /** A trace ID in the W3C format. */
    static final String TRACE_ID = "[0-9a-f]{32}";

    private static final String SETTINGS = "config/application.yaml";
    private static final String REPORTS = "definitions/reports/";
    private static final String SQL = "definitions/sql/";
    private static final String TEMPLATE = "definitions/templates/sales.xlsx";
    private static final String YAML = ".yaml";

    /** The data source line of the definitions; a test adds database settings below it. */
    static final String DATASOURCE = "  datasource: " + SALES_DB + "\n";

    static final String DEFINITION = """
            formatVersion: 1
            reportId: SALES_QTR
            owner: finance
            database:
              datasource: SALES_DB
            parameters:
              - { name: REPORT_YEAR,    type: Integer,       source: input, required: true, min: 2000, max: 2100 }
              - { name: REPORT_QUARTER, type: Integer,       source: input, required: true, min: 1, max: 4 }
              - { name: REGION,         type: String,        source: fixed, value: 007 }
              - { name: RUN_TIMESTAMP,  type: LocalDateTime, source: system }
              - { name: PERIOD_START,   type: LocalDate,     source: derived, expression: "quarterStart(REPORT_YEAR, REPORT_QUARTER)" }
              - { name: PERIOD_END,     type: LocalDate,     source: derived, expression: "quarterEnd(REPORT_YEAR, REPORT_QUARTER)" }
            datasets:
              sales: { query: ../sql/sales.sql }
            output:
              type: TEMPLATE
              template: ../templates/sales.xlsx
              fileName: "sales_{REPORT_YEAR}Q{REPORT_QUARTER}.xlsx"
              textFormats: { date: MM/dd/yyyy }
            destination: { target: SALES_REPORTS }
            """;

    static final String QUERY = """
            -- saved by SQL Server tools with a byte-order mark
            SELECT item AS ITEM, amount AS AMOUNT
            FROM   sale
            WHERE  region = :REGION AND sold_on BETWEEN :PERIOD_START AND :PERIOD_END
            ORDER  BY item;
            """;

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
                """.formatted(SALES_DB, DATABASE));
        environment(ENVIRONMENT, "${report.home}/" + OUTPUT);
        writeReport(SALES_QTR, DEFINITION);
        writeSql("sales.sql", "﻿" + QUERY);
        template("{{sales.ITEM}}", "{{sales.AMOUNT}}");
        database = DriverManager.getConnection(DATABASE);
        execute("CREATE TABLE sale(item VARCHAR(20), amount DECIMAL(10,2), region VARCHAR(3), sold_on DATE)");
        execute("""
                INSERT INTO sale VALUES
                  ('Mouse', 20.50, '007', '2025-10-01'), ('Laptop', 700, '007', '2025-12-31'),
                  ('Too early', 1, '007', '2025-09-30'), ('Too late', 1, '007', '2026-01-01'),
                  ('Other region', 1, '7', '2025-11-01')""");
        System.setProperty(ReportEngineApplication.HOME_PROPERTY, home.toString());
        serverEnvironment(ENVIRONMENT);
    }

    @AfterEach
    void tearDown() throws Exception {
        for (String property : List.of(ReportEngineApplication.HOME_PROPERTY, ReportEngineApplication.ENVIRONMENT_PROPERTY,
                "spring.profiles.active")) {
            System.clearProperty(property);
        }
        database.close();
        // In production the process ends here. Windows can't delete the folder while the log file is open.
        ((LoggerContext) LoggerFactory.getILoggerFactory()).stop();
    }

    static int run(String... arguments) {
        return ReportEngineApplication.execute(arguments);
    }

    /** Runs a report for the fixture's year and quarter, with more arguments if given. */
    static int runReport(String reportId, String... more) {
        List<String> arguments = new ArrayList<>(List.of("--REPORT_ID=" + reportId));
        arguments.addAll(List.of(SALES_INPUTS));
        arguments.addAll(List.of(more));
        return run(arguments.toArray(String[]::new));
    }

    /** Runs the fixture's report. */
    static int runSales(String... more) {
        return runReport(SALES_QTR, more);
    }

    static int checkConfig(String... more) {
        List<String> arguments = new ArrayList<>(List.of(CHECK_CONFIG));
        arguments.addAll(List.of(more));
        return run(arguments.toArray(String[]::new));
    }

    static void assertExit(ExitCode expected, int actual) {
        assertEquals(expected.code(), actual, "exit code");
    }

    static void assertExit(ExitCode expected, int actual, String message) {
        assertEquals(expected.code(), actual, message);
    }

    /** Each text is on standard output. */
    static void assertOut(CapturedOutput console, String... texts) {
        for (String text : texts) {
            assertTrue(console.getOut().contains(text), text + " is not in: " + console.getOut());
        }
    }

    /** Each text is on standard output or standard error. */
    static void assertConsole(CapturedOutput console, String... texts) {
        for (String text : texts) {
            assertTrue(console.getAll().contains(text), text + " is not in: " + console.getAll());
        }
    }

    void assertNoReport() throws IOException {
        assertEquals(List.of(), reports(), "no report may be written");
    }

    /** The files in the destination folder. */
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

    /** Settings of an environment whose destination is {@code folder}. */
    void environment(String name, String folder) throws IOException {
        write("config/application-" + name + YAML,
                "report:\n  destinations:\n    " + SALES_REPORTS + ": { folder: \"" + folder + "\" }\n");
    }

    /** The environment of the server, as its REPORT_ENV would give it. */
    static void serverEnvironment(String name) {
        System.setProperty(ReportEngineApplication.ENVIRONMENT_PROPERTY, name);
    }

    void writeReport(String reportId, String definition) throws IOException {
        write(REPORTS + reportId + YAML, definition);
    }

    void writeSql(String name, String sql) throws IOException {
        write(SQL + name, sql);
    }

    void write(String name, String content) throws IOException {
        Path file = home.resolve(name);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    void template(String item, String amount) throws IOException {
        template(new String[][] {{"Region {{REGION}}, {{PERIOD_START}} to {{PERIOD_END}}"}, {"Item", "Amount"}, {item, amount}});
    }

    void template(String[][] cells) throws IOException {
        Path file = home.resolve(TEMPLATE);
        Files.createDirectories(file.getParent());
        try (XSSFWorkbook workbook = new XSSFWorkbook(); OutputStream out = Files.newOutputStream(file)) {
            Sheet sheet = workbook.createSheet("Sales");
            for (int r = 0; r < cells.length; r++) {
                for (int c = 0; c < cells[r].length; c++) {
                    (c == 0 ? sheet.createRow(r) : sheet.getRow(r)).createCell(c).setCellValue(cells[r][c]);
                }
            }
            workbook.write(out);
        }
    }

    void execute(String sql) throws SQLException {
        execute(database, sql);
    }

    static void execute(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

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

    List<String> files(String folder) throws IOException {
        if (!Files.exists(home.resolve(folder))) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(home.resolve(folder))) {
            return files.map(file -> file.getFileName().toString()).sorted().toList();
        }
    }

    /** Every line of every log file, which must all be JSON. */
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
