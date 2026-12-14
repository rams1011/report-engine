package com.tx.report;

import ch.qos.logback.classic.LoggerContext;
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

/** A small report with its settings, database and template, and helpers to run it and look at the result. */
@ExtendWith(OutputCaptureExtension.class)
abstract class EngineFixture {

    static final String DATABASE = "jdbc:h2:mem:sales;MODE=MSSQLServer";

    static final String DEFINITION = """
            formatVersion: 1
            reportId: SALES_QTR
            owner: finance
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
        write("config/application.yaml", """
                report:
                  definitions-folder: ${report.home}/definitions
                  datasources:
                    SALES_DB:
                      url: "%s"
                """.formatted(DATABASE));
        write("config/application-test.yaml", """
                report:
                  destinations:
                    SALES_REPORTS: { folder: "${report.home}/output" }
                """);
        write("definitions/reports/SALES_QTR.yaml", DEFINITION);
        write("definitions/sql/sales.sql", "﻿" + QUERY);
        template("{{sales.ITEM}}", "{{sales.AMOUNT}}");
        database = DriverManager.getConnection(DATABASE);
        try (Statement sql = database.createStatement()) {
            sql.execute("CREATE TABLE sale(item VARCHAR(20), amount DECIMAL(10,2), region VARCHAR(3), sold_on DATE)");
            sql.execute("""
                    INSERT INTO sale VALUES
                      ('Mouse', 20.50, '007', '2025-10-01'), ('Laptop', 700, '007', '2025-12-31'),
                      ('Too early', 1, '007', '2025-09-30'), ('Too late', 1, '007', '2026-01-01'),
                      ('Other region', 1, '7', '2025-11-01')""");
        }
        System.setProperty("report.home", home.toString());
        System.setProperty("report.env", "test");
    }

    @AfterEach
    void tearDown() throws Exception {
        for (String property : List.of("report.home", "report.env", "spring.profiles.active")) {
            System.clearProperty(property);
        }
        database.close();
        // In production the process ends here. Windows can't delete the folder while the log file is open.
        ((LoggerContext) LoggerFactory.getILoggerFactory()).stop();
    }

    static int run(String... arguments) {
        return ReportEngineApplication.execute(arguments);
    }

    void settings(String url) throws IOException {
        write("config/application.yaml", Files.readString(home.resolve("config/application.yaml")).replace(DATABASE, url));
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
        Path file = home.resolve("definitions/templates/sales.xlsx");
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
        try (Statement statement = database.createStatement()) {
            statement.execute(sql);
        }
    }

    List<List<String>> rows(String file) throws IOException {
        List<List<String>> rows = new ArrayList<>();
        try (Workbook workbook = WorkbookFactory.create(home.resolve("output").resolve(file).toFile(), null, true)) {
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
