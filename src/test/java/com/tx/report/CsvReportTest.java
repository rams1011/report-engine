package com.tx.report;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.system.CapturedOutput;

import java.nio.file.Files;
import java.util.List;

import static com.tx.report.run.ExitCode.INVALID;
import static com.tx.report.run.ExitCode.REPORT_FAILURE;
import static com.tx.report.run.ExitCode.SUCCESS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** The fixture's report as a CSV file. */
class CsvReportTest extends EngineFixture {

    private static final String CSV_FILE = "sales_2025Q4.csv";
    private static final String TEMPLATE_FILE = "definitions/templates/sales.csv.tmpl";

    static final String CSV_DEFINITION = DEFINITION.replace("""
              type: EXCEL
              template: ../templates/sales.xlsx
              fileName: "sales_{REPORT_YEAR}Q{REPORT_QUARTER}.xlsx"
            """, """
              type: CSV
              template: ../templates/sales.csv.tmpl
              fileName: "sales_{REPORT_YEAR}Q{REPORT_QUARTER}.csv"
            """);

    private static final String TEMPLATE = """
            Region,{{REGION}}
            Item,Amount,Sold from
            {{#each sales}}
            {{ITEM}},{{AMOUNT}},{{PERIOD_START}}
            {{/each}}
            """;

    @BeforeEach
    void csvReport() throws Exception {
        assertFalse(CSV_DEFINITION.equals(DEFINITION), "the fixture's output has changed");
        writeReport(SALES_QTR, CSV_DEFINITION);
        write(TEMPLATE_FILE, TEMPLATE);
    }

    @Test
    void theReportIsWrittenAsCsv() throws Exception {
        assertExit(SUCCESS, runSales());
        assertEquals(List.of(CSV_FILE), reports());
        assertEquals("Region,007\r\nItem,Amount,Sold from\r\nLaptop,700.00,10/01/2025\r\nMouse,20.50,10/01/2025\r\n",
                Files.readString(home.resolve(OUTPUT).resolve(CSV_FILE)));
        assertExit(SUCCESS, checkConfig());
    }

    @Test
    void theDefinitionsCsvSettingsAreUsed() throws Exception {
        writeReport(SALES_QTR, CSV_DEFINITION.replace("  textFormats:", "  csv: { delimiter: \";\", lineEnding: LF, bom: true }\n  textFormats:"));
        write(TEMPLATE_FILE, "Item;Amount\n{{#each sales}}\n{{sales.ITEM}};{{sales.AMOUNT:#,##0.00}}\n{{/each}}\n");
        execute("UPDATE sale SET amount = 1234.5 WHERE item = 'Laptop'");
        assertExit(SUCCESS, runSales());
        assertEquals("﻿Item;Amount\nLaptop;1,234.50\nMouse;20.50\n", Files.readString(home.resolve(OUTPUT).resolve(CSV_FILE)));
    }

    @Test
    void mistakesInTheTemplateAreFoundBeforeAnyQueryRuns(CapturedOutput console) throws Exception {
        write(TEMPLATE_FILE, "{{UNKNOWN}},{{sales}}\n{{#each sales}}\nx\n");
        assertExit(INVALID, runSales());
        assertOut(console, "templates/sales.csv.tmpl, line 2: {{#each sales}} has no {{/each}}",
                "templates/sales.csv.tmpl, line 1: {{UNKNOWN}}: UNKNOWN is not a parameter or a dataset",
                "templates/sales.csv.tmpl, line 1: {{sales}}: sales is a dataset; use {{sales.COLUMN}}");
        assertFalse(console.getOut().contains("query sales"), console.getOut());
        assertNoReport();
        assertExit(INVALID, checkConfig());
    }

    @Test
    void aColumnTheQueryDoesNotGiveFailsTheReport(CapturedOutput console) throws Exception {
        write(TEMPLATE_FILE, TEMPLATE.replace("{{AMOUNT}}", "{{PRICE}}"));
        assertExit(REPORT_FAILURE, runSales());
        assertOut(console, "Template uses data that is missing: {{PRICE}} at line 4");
        assertNoReport();
    }

    /** A line with a dataset's columns is written once per row, as a row is in an Excel template. */
    @Test
    void aLineWithColumnsRepeatsWithoutABlock() throws Exception {
        write(TEMPLATE_FILE, "Item,Amount\n{{sales.ITEM}},{{sales.AMOUNT}}\nEnd\n");
        assertExit(SUCCESS, runSales());
        assertEquals("Item,Amount\r\nLaptop,700.00\r\nMouse,20.50\r\nEnd\r\n",
                Files.readString(home.resolve(OUTPUT).resolve(CSV_FILE)));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "PRODUCE | 1 | 'Region,007\r\nItem,Amount,Sold from\r\n'",
            "SKIP    | 0 | ''"})
    void withoutDataTheDefinitionDecides(String whenEmpty, int files, String content) throws Exception {
        writeReport(SALES_QTR, CSV_DEFINITION.replace("type: CSV", "type: CSV\n  whenEmpty: " + whenEmpty));
        execute("DELETE FROM sale");
        assertExit(SUCCESS, runSales());
        assertEquals(files, reports().size());
        if (files == 1) {
            assertEquals(content, Files.readString(home.resolve(OUTPUT).resolve(CSV_FILE)));
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Q{REPORT_QUARTER}.csv\"           | Q{REPORT_QUARTER}.xlsx\"                       | output.fileName must end with .csv for type CSV",
            "type: CSV                         | 'type: CSV\n  maxRows: 1000001'               | output.maxRows must be from 1 to 1000000 for type CSV",
            "type: CSV                         | 'type: CSV\n  csv: { encoding: windows-1252, bom: true }' | output.csv.bom is only for encoding UTF-8",
            "type: CSV                         | 'type: CSV\n  csv: { delimiter: \":\" }'   | 'output.csv.delimiter '':'' is not known; use one of ,, ;, |, TAB'",
            "type: CSV                         | 'type: EXCEL\n  csv: { bom: true }'           | output.csv is only for type CSV"})
    void mistakesInTheDefinition(String correct, String mistake, String problem, CapturedOutput console) throws Exception {
        String definition = CSV_DEFINITION.replace(correct, mistake);
        assertFalse(definition.equals(CSV_DEFINITION), "the mistake is not in the definition");
        writeReport(SALES_QTR, definition);
        assertExit(INVALID, runSales());
        assertOut(console, problem);
    }
}
