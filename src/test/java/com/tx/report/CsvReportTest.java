package com.tx.report;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.system.CapturedOutput;

import java.io.IOException;
import java.nio.file.Files;
import java.util.List;

import static com.tx.report.run.ExitCode.INVALID;
import static com.tx.report.run.ExitCode.REPORT_FAILURE;
import static com.tx.report.run.ExitCode.SUCCESS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** The All7 YTD report as a CSV file, with the demo's CSV template: a header, a line per company and a trailer. */
class CsvReportTest extends EngineFixture {

    private static final String CSV_FILE = "quicksolver_all7_ytd_202610.csv";
    private static final String TEMPLATE_FILE = TEMPLATES + CSV_TEMPLATE;

    static final String CSV_DEFINITION = DEFINITION.replace("""
              dwp:       { query: ../sql/all7-dwp.sql }
              surcharge: { query: ../sql/all7-surcharge.sql }
            output:
              type: EXCEL
              template: ../templates/quicksolver-all7-ytd.xlsx
              fileName: "quicksolver_all7_ytd_{REPORT_YEAR}{REPORT_MONTH:00}.xlsx"
            """, """
              dwp:    { query: ../sql/all7-dwp.sql }
              totals: { query: ../sql/all7-dwp-totals.sql, shape: row }
            output:
              type: CSV
              template: ../templates/quicksolver-all7-ytd.csv.tmpl
              fileName: "quicksolver_all7_ytd_{REPORT_YEAR}{REPORT_MONTH:00}.csv"
            """);

    /** The demo's file, with RUN_TIMESTAMP in place of the time of the run. */
    private static final String ALL7_CSV = """
            H,QUICKSOLVER_ALL7,20260101,20261031,RUN_TIMESTAMP\r
            Record,Company,Written premium,DIA rate\r
            D,01,150000.50,2.36\r
            D,02,80000.00,2.38\r
            T,2,230000.50,\r
            """;

    @BeforeEach
    void csvReport() throws Exception {
        assertFalse(CSV_DEFINITION.equals(DEFINITION), "the fixture's output has changed");
        writeReport(ALL7_YTD, CSV_DEFINITION);
    }

    @Test
    void theReportIsWrittenAsCsv() throws Exception {
        assertExit(SUCCESS, runAll7());
        assertEquals(List.of(CSV_FILE), reports());
        assertEquals(ALL7_CSV, csv());
        assertExit(SUCCESS, checkConfig());
    }

    @Test
    void theDefinitionsCsvSettingsAreUsed() throws Exception {
        writeReport(ALL7_YTD, CSV_DEFINITION.replace("  textFormats:", "  csv: { delimiter: \";\", lineEnding: LF, bom: true }\n  textFormats:"));
        write(TEMPLATE_FILE, "Company;Written premium\n{{#each dwp}}\n{{dwp.COMPANY_CD}};{{dwp.WRITTEN_PREMIUM:#,##0.00}}\n{{/each}}\n");
        assertExit(SUCCESS, runAll7());
        assertEquals("﻿Company;Written premium\n01;150,000.50\n02;80,000.00\n", csv());
    }

    @Test
    void mistakesInTheTemplateAreFoundBeforeAnyQueryRuns(CapturedOutput console) throws Exception {
        write(TEMPLATE_FILE, "{{UNKNOWN}},{{dwp}}\n{{#each dwp}}\nx\n");
        assertExit(INVALID, runAll7());
        assertOut(console, "templates/quicksolver-all7-ytd.csv.tmpl, line 2: {{#each dwp}} has no {{/each}}",
                "templates/quicksolver-all7-ytd.csv.tmpl, line 1: {{UNKNOWN}}: UNKNOWN is not a parameter or a dataset",
                "templates/quicksolver-all7-ytd.csv.tmpl, line 1: {{dwp}}: dwp is a dataset; use {{dwp.COLUMN}}");
        assertFalse(console.getOut().contains("query dwp"), console.getOut());
        assertNoReport();
        assertExit(INVALID, checkConfig());
    }

    @Test
    void aColumnTheQueryDoesNotGiveFailsTheReport(CapturedOutput console) throws Exception {
        write(TEMPLATE_FILE, Files.readString(home.resolve(TEMPLATE_FILE)).replace("{{WRITTEN_PREMIUM:0.00}}", "{{PREMIUM}}"));
        assertExit(REPORT_FAILURE, runAll7());
        assertOut(console, "Template uses data that is missing: {{PREMIUM}} at line 4");
        assertNoReport();
    }

    @Test
    void textMayStandAroundPlaceholders() throws Exception {
        write(TEMPLATE_FILE, "Through: {{YTD_END:MM/dd/yyyy}}\n\"Total: {{totals.WRITTEN_PREMIUM:#,##0.00}} USD\"\nCompany {{dwp.COMPANY_CD}}\n");
        assertExit(SUCCESS, runAll7());
        assertEquals("Through: 10/31/2026\r\n\"Total: 230,000.50 USD\"\r\nCompany 01\r\nCompany 02\r\n", csv());
    }

    @Test
    void mistakesInTextWithPlaceholdersAreFound(CapturedOutput console) throws Exception {
        write(TEMPLATE_FILE, "Run Date: {{UNKNOWN}}\n");
        assertExit(INVALID, checkConfig());
        assertOut(console, "line 1: {{UNKNOWN}}: UNKNOWN is not a parameter or a dataset");
    }

    @Test
    void aLineWithColumnsRepeatsWithoutABlock() throws Exception {
        // A line with a dataset's columns is written once per row, as a row is in an Excel template.
        write(TEMPLATE_FILE, "Company,Written premium\n{{dwp.COMPANY_CD}},{{dwp.WRITTEN_PREMIUM}}\nEnd\n");
        assertExit(SUCCESS, runAll7());
        assertEquals("Company,Written premium\r\n01,150000.50\r\n02,80000.00\r\nEnd\r\n", csv());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "PRODUCE | 1 | 'H,QUICKSOLVER_ALL7,20260101,20261031,RUN_TIMESTAMP\r\nRecord,Company,Written premium,DIA rate\r\nT,0,,\r\n'",
            "SKIP    | 0 | ''"})
    void withoutDataTheDefinitionDecides(String whenEmpty, int files, String content) throws Exception {
        writeReport(ALL7_YTD, CSV_DEFINITION.replace("type: CSV", "type: CSV\n  whenEmpty: " + whenEmpty));
        execute("DELETE FROM premium");
        assertExit(SUCCESS, runAll7());
        assertEquals(files, reports().size());
        if (files == 1) {
            assertEquals(content, csv());
        }
    }

    /** Without a template, the one dataset is written as it is. */
    static final String PLAIN_DEFINITION = CSV_DEFINITION
            .replace("  template: ../templates/quicksolver-all7-ytd.csv.tmpl\n", "")
            .replace("  totals: { query: ../sql/all7-dwp-totals.sql, shape: row }\n", "");

    @Test
    void withoutATemplateTheQueryIsWrittenAsItIs(CapturedOutput console) throws Exception {
        assertFalse(PLAIN_DEFINITION.contains("template"), "the template is still in the definition");
        writeReport(ALL7_YTD, PLAIN_DEFINITION);
        assertExit(SUCCESS, runAll7());
        assertEquals("COMPANY_CD,WRITTEN_PREMIUM,DIA_RATE\r\n01,150000.50,2.36\r\n02,80000.00,2.38\r\n", csv());
        assertOut(console, "Writing quicksolver_all7_ytd_202610.csv with the columns of dataset dwp, without a template");
        assertExit(SUCCESS, checkConfig());
    }

    @Test
    void withoutATemplateDatesNullsAndFormulasAreWrittenAsWithOne() throws Exception {
        writeReport(ALL7_YTD, PLAIN_DEFINITION);
        writeSql("all7-dwp.sql", """
                SELECT company_cd    AS COMPANY_CD,
                       premium_month AS PREMIUM_MONTH,
                       CASE WHEN company_cd = '01' THEN '=' || CAST(dia_rate AS VARCHAR(10)) END AS DIA_RATE
                FROM   premium
                WHERE  premium_month BETWEEN :YTD_START AND :YTD_END
                ORDER  BY company_cd, premium_month
                """);
        assertExit(SUCCESS, runAll7());
        assertEquals("COMPANY_CD,PREMIUM_MONTH,DIA_RATE\r\n01,01/01/2026,'=2.36\r\n01,10/01/2026,'=2.36\r\n02,03/01/2026,\r\n",
                csv());
    }

    @Test
    void withoutATemplateTheCsvSettingsAreUsed() throws Exception {
        writeReport(ALL7_YTD, PLAIN_DEFINITION.replace("  textFormats:",
                "  csv: { delimiter: \"|\", lineEnding: LF, bom: true }\n  textFormats:"));
        assertExit(SUCCESS, runAll7());
        assertEquals("﻿COMPANY_CD|WRITTEN_PREMIUM|DIA_RATE\n01|150000.50|2.36\n02|80000.00|2.38\n", csv());
    }

    @Test
    void withoutATemplateOrRowsTheFileHasTheHeader() throws Exception {
        writeReport(ALL7_YTD, PLAIN_DEFINITION);
        execute("DELETE FROM premium");
        assertExit(SUCCESS, runAll7());
        assertEquals("COMPANY_CD,WRITTEN_PREMIUM,DIA_RATE\r\n", csv());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "'dwp:    { query: ../sql/all7-dwp.sql }' | 'dwp:    { query: ../sql/all7-dwp.sql }\n  surcharge: { query: ../sql/all7-surcharge.sql }' | output.template is missing; without a template a CSV report has exactly one dataset, but this one has 2",
            "'dwp:    { query: ../sql/all7-dwp.sql }' | 'dwp:    { query: ../sql/all7-dwp.sql, shape: row }' | output.template is missing; without a template the dataset must have shape rows, but dwp has shape row",
            "'dwp:    { query: ../sql/all7-dwp.sql }' | 'dwp:    { api: POLICY_API, path: /v1/premiums }' | output.template is missing; without a template the dataset must come from a query, but dwp comes from an API",
            "type: CSV                               | type: EXCEL                                         | output.template is missing"})
    void withoutATemplate(String correct, String mistake, String problem, CapturedOutput console) throws Exception {
        String definition = PLAIN_DEFINITION.replace(correct, mistake);
        assertFalse(definition.equals(PLAIN_DEFINITION), "the mistake is not in the definition");
        writeReport(ALL7_YTD, definition);
        assertExit(INVALID, runAll7());
        assertOut(console, problem);
        assertNoReport();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "{REPORT_MONTH:00}.csv\"           | {REPORT_MONTH:00}.xlsx\"                     | output.fileName must end with .csv for type CSV",
            "type: CSV                         | 'type: CSV\n  maxRows: 1000001'               | output.maxRows must be from 1 to 1000000 for type CSV",
            "type: CSV                         | 'type: CSV\n  csv: { encoding: windows-1252, bom: true }' | output.csv.bom is only for encoding UTF-8",
            "type: CSV                         | 'type: CSV\n  csv: { delimiter: \":\" }'   | 'output.csv.delimiter '':'' is not known; use one of ,, ;, |, TAB'",
            "type: CSV                         | 'type: EXCEL\n  csv: { bom: true }'           | output.csv is only for type CSV"})
    void mistakesInTheDefinition(String correct, String mistake, String problem, CapturedOutput console) throws Exception {
        String definition = CSV_DEFINITION.replace(correct, mistake);
        assertFalse(definition.equals(CSV_DEFINITION), "the mistake is not in the definition");
        writeReport(ALL7_YTD, definition);
        assertExit(INVALID, runAll7());
        assertOut(console, problem);
    }

    /** Returns the written file, with RUN_TIMESTAMP in place of the time in the header line. */
    private String csv() throws IOException {
        return Files.readString(home.resolve(OUTPUT).resolve(CSV_FILE)).replaceFirst("^(﻿?H,[^\r\n]*),\\d{14}(?=\r?\n)", "$1,RUN_TIMESTAMP");
    }
}
