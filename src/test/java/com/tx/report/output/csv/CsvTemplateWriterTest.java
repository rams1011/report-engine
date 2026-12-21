package com.tx.report.output.csv;

import com.tx.report.TestSettings;
import com.tx.report.definition.ReportDefinition;
import com.tx.report.definition.ReportDefinition.Csv;
import com.tx.report.definition.ReportDefinition.Dataset;
import com.tx.report.definition.ReportDefinition.Delimiter;
import com.tx.report.definition.ReportDefinition.Encoding;
import com.tx.report.definition.ReportDefinition.LineEnding;
import com.tx.report.definition.ReportDefinition.Shape;
import com.tx.report.definition.SqlSource;
import com.tx.report.parameter.ParameterType;
import com.tx.report.run.ExitCode;
import com.tx.report.run.ReportException;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.tx.report.parameter.TestParameter.input;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Tests how a run hands a CSV template, its data and its settings to the template engine, and the exit codes. */
class CsvTemplateWriterTest {

    private static final Csv LF = new Csv(Delimiter.COMMA, Encoding.UTF_8, false, LineEnding.LF, true);

    private final Map<String, Object> parameters = new LinkedHashMap<>(Map.of("REPORT_YEAR", 2026));
    private final Map<String, List<Map<String, Object>>> datasets = new LinkedHashMap<>();

    @Test
    void parametersRowsAndTheOneRowDataset() throws Exception {
        rows("dwp", row("COMPANY_CD", "01", "WRITTEN_PREMIUM", new BigDecimal("150000.5"), "DIA_RATE", "2.36"),
                row("COMPANY_CD", "02", "WRITTEN_PREMIUM", new BigDecimal("80000"), "DIA_RATE", "2.38"));
        rows("totals", row("COMPANIES", 2L, "WRITTEN_PREMIUM", new BigDecimal("230000.5")));
        assertEquals("H,2026\nD,01,150000.50,2.36\nD,02,80000.00,2.38\nT,2,\"230,000.50\"\n", fill("""
                H,{{REPORT_YEAR}}
                {{#each dwp}}
                D,{{COMPANY_CD}},{{WRITTEN_PREMIUM:0.00}},{{DIA_RATE}}
                {{/each}}
                T,{{totals.COMPANIES}},{{totals.WRITTEN_PREMIUM:#,##0.00}}
                """, LF));
    }

    @Test
    void withoutRowsOnlyTheFixedLinesAreWritten() throws Exception {
        // As in a configuration check: no rows, and none for the one-row dataset.
        rows("dwp");
        rows("totals");
        assertEquals("Company\nTotal,\n", fill("Company\n{{#each dwp}}\n{{COMPANY_CD}}\n{{/each}}\nTotal,{{totals.WRITTEN_PREMIUM}}", LF));
    }

    @Test
    void theDefinitionsSettingsAndTextFormats() throws Exception {
        parameters.put("YTD_THROUGH", "=a;b");
        parameters.put("YTD_END", LocalDate.of(2026, 10, 31));
        assertEquals("'=a;b,31.10.2026\r\n", fill("{{YTD_THROUGH}},{{YTD_END}}", Csv.DEFAULT));
        assertEquals("\"=a;b\";31.10.2026\n", fill("{{YTD_THROUGH}};{{YTD_END}}",
                new Csv(Delimiter.SEMICOLON, Encoding.UTF_8, false, LineEnding.LF, false)));
        byte[] bom = bytes("é", new Csv(Delimiter.COMMA, Encoding.UTF_8, true, LineEnding.CRLF, true));
        assertArrayEquals(new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF, (byte) 0xC3, (byte) 0xA9, '\r', '\n'}, bom);
        parameters.put("YTD_THROUGH", "café");
        assertArrayEquals("café\n".getBytes(Charset.forName("windows-1252")),
                bytes("{{YTD_THROUGH}}", new Csv(Delimiter.COMMA, Encoding.WINDOWS_1252, false, LineEnding.LF, true)));
    }

    @Test
    void aValueThatTheEncodingCantHoldFailsTheReport() {
        parameters.put("YTD_THROUGH", "Zürich ✓");
        ReportException failure = assertThrows(ReportException.class, () -> fill("{{YTD_THROUGH}}",
                new Csv(Delimiter.COMMA, Encoding.WINDOWS_1252, false, LineEnding.LF, true)));
        assertEquals(ExitCode.REPORT_FAILURE, failure.exitCode());
        assertEquals("Template t.csv.tmpl could not be filled: line 1, {{YTD_THROUGH}}: the value has characters that windows-1252"
                + " can't hold", failure.getMessage());
    }

    @Test
    void aMissingColumnFailsTheReport() {
        rows("dwp", row("COMPANY_CD", "01", "DIA_RATE", "2.36"));
        ReportException failure = assertThrows(ReportException.class, () -> fill("{{#each dwp}}\n{{WRITTEN_PREMIUM}}\n{{/each}}", LF));
        assertEquals(ExitCode.REPORT_FAILURE, failure.exitCode());
        assertEquals("Template t.csv.tmpl could not be filled: Template uses data that is missing: {{WRITTEN_PREMIUM}} at line 2",
                failure.getMessage());
    }

    @Test
    void aFormatThatDoesNotSuitTheValueFailsTheReportWithTheRow() {
        rows("dwp", row("COMPANY_CD", "01"));
        ReportException failure = assertThrows(ReportException.class, () -> fill("{{#each dwp}}\n{{COMPANY_CD:0.00}}\n{{/each}}", LF));
        assertEquals(ExitCode.REPORT_FAILURE, failure.exitCode());
        assertEquals("Template t.csv.tmpl could not be filled: line 2, {{COMPANY_CD:0.00}}, row 1: a format is only for numbers"
                + " and dates", failure.getMessage());
    }

    @Test
    void aBrokenTemplateIsInvalid() {
        ReportException failure = assertThrows(ReportException.class, () -> fill("{{#each dwp}}\nx", LF));
        assertEquals(ExitCode.INVALID, failure.exitCode());
        assertEquals("Template t.csv.tmpl has mistakes:" + System.lineSeparator() + "  - line 1: {{#each dwp}} has no {{/each}}",
                failure.getMessage());
    }

    /** Sets a dataset's rows. */
    @SafeVarargs
    private void rows(String dataset, Map<String, Object>... rows) {
        datasets.put(dataset, Arrays.asList(rows));
    }

    /** Returns a row from names and values in turn. */
    private static Map<String, Object> row(Object... namesAndValues) {
        Map<String, Object> row = new LinkedHashMap<>();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            row.put((String) namesAndValues[i], namesAndValues[i + 1]);
        }
        return row;
    }

    /** Fills a template and returns the file's text. */
    private String fill(String template, Csv csv) throws Exception {
        return new String(bytes(template, csv), csv.encoding().charset());
    }

    /** Fills a template and returns the file's bytes. */
    private byte[] bytes(String template, Csv csv) throws Exception {
        List<Dataset> list = datasets.keySet().stream()
                .map(name -> new Dataset(name, SqlSource.file(name + ".sql"), null, name.equals("totals") ? Shape.ROW : Shape.ROWS)).toList();
        ReportDefinition report = new ReportDefinition("QUICKSOLVER_ALL7_YTD", "finance-reports", "POLICY_DB", TestSettings.DATABASE,
                List.of(input("REPORT_YEAR", ParameterType.INTEGER)), list,
                new ReportDefinition.Output(ReportDefinition.OutputType.CSV, "t.csv.tmpl", "quicksolver_all7_ytd.csv", 100,
                        ReportDefinition.WhenEmpty.PRODUCE, new ReportDefinition.TextFormats("dd.MM.yyyy", "yyyy-MM-dd HH:mm:ss",
                        "HH:mm:ss"), csv),
                new ReportDefinition.Destination("FINANCE_REPORTS", null, null));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new CsvTemplateWriter(name -> template.getBytes(StandardCharsets.UTF_8))
                .write(report, new HashMap<>(parameters), datasets, out);
        return out.toByteArray();
    }
}
