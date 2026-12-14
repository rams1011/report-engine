package com.tx.report.output.csv;

import com.tx.report.TestSettings;
import com.tx.report.definition.ReportDefinition;
import com.tx.report.definition.ReportDefinition.Csv;
import com.tx.report.definition.ReportDefinition.Dataset;
import com.tx.report.definition.ReportDefinition.Delimiter;
import com.tx.report.definition.ReportDefinition.Encoding;
import com.tx.report.definition.ReportDefinition.LineEnding;
import com.tx.report.definition.ReportDefinition.Shape;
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

/**
 * How a run hands a CSV template to the template engine: the data, the definition's settings, and the exit codes of
 * what fails. The engine's own rules are tested with it.
 */
class CsvTemplateWriterTest {

    private static final Csv LF = new Csv(Delimiter.COMMA, Encoding.UTF_8, false, LineEnding.LF, true);

    private final Map<String, Object> parameters = new LinkedHashMap<>(Map.of("REPORT_YEAR", 2026));
    private final Map<String, List<Map<String, Object>>> datasets = new LinkedHashMap<>();

    @Test
    void parametersRowsAndTheOneRowDataset() throws Exception {
        rows("dwp", row("CO", "01", "PREMIUM", new BigDecimal("125000.5")), row("CO", "02", "PREMIUM", new BigDecimal("98000")));
        rows("totals", row("N", 2L, "PREMIUM", new BigDecimal("223000.5")));
        assertEquals("H,2026\nD,01,125000.50\nD,02,98000.00\nT,2,\"223,000.50\"\n", fill("""
                H,{{REPORT_YEAR}}
                {{#each dwp}}
                D,{{CO}},{{PREMIUM:0.00}}
                {{/each}}
                T,{{totals.N}},{{totals.PREMIUM:#,##0.00}}
                """, LF));
    }

    /** As in a configuration check: no rows, and none for the one-row dataset. */
    @Test
    void withoutRowsOnlyTheFixedLinesAreWritten() throws Exception {
        rows("dwp");
        rows("totals");
        assertEquals("Company\nTotal,\n", fill("Company\n{{#each dwp}}\n{{CO}}\n{{/each}}\nTotal,{{totals.PREMIUM}}", LF));
    }

    @Test
    void theDefinitionsSettingsAndTextFormats() throws Exception {
        parameters.put("V", "=a;b");
        parameters.put("D", LocalDate.of(2026, 10, 31));
        assertEquals("'=a;b,31.10.2026\r\n", fill("{{V}},{{D}}", Csv.DEFAULT));
        assertEquals("\"=a;b\";31.10.2026\n", fill("{{V}};{{D}}",
                new Csv(Delimiter.SEMICOLON, Encoding.UTF_8, false, LineEnding.LF, false)));
        byte[] bom = bytes("é", new Csv(Delimiter.COMMA, Encoding.UTF_8, true, LineEnding.CRLF, true));
        assertArrayEquals(new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF, (byte) 0xC3, (byte) 0xA9, '\r', '\n'}, bom);
        parameters.put("V", "café");
        assertArrayEquals("café\n".getBytes(Charset.forName("windows-1252")),
                bytes("{{V}}", new Csv(Delimiter.COMMA, Encoding.WINDOWS_1252, false, LineEnding.LF, true)));
    }

    @Test
    void aValueThatTheEncodingCantHoldFailsTheReport() {
        parameters.put("V", "Zürich ✓");
        ReportException failure = assertThrows(ReportException.class, () -> fill("{{V}}",
                new Csv(Delimiter.COMMA, Encoding.WINDOWS_1252, false, LineEnding.LF, true)));
        assertEquals(ExitCode.REPORT_FAILURE, failure.exitCode());
        assertEquals("Template t.csv.tmpl could not be filled: line 1, {{V}}: the value has characters that windows-1252"
                + " can't hold", failure.getMessage());
    }

    @Test
    void aMissingColumnFailsTheReport() {
        rows("dwp", row("CO", "01", "LINE", "Auto"));
        ReportException failure = assertThrows(ReportException.class, () -> fill("{{#each dwp}}\n{{PREMIUM}}\n{{/each}}", LF));
        assertEquals(ExitCode.REPORT_FAILURE, failure.exitCode());
        assertEquals("Template t.csv.tmpl could not be filled: Template uses data that is missing: {{PREMIUM}} at line 2",
                failure.getMessage());
    }

    @Test
    void aFormatThatDoesNotSuitTheValueFailsTheReportWithTheRow() {
        rows("dwp", row("CO", "01"));
        ReportException failure = assertThrows(ReportException.class, () -> fill("{{#each dwp}}\n{{CO:0.00}}\n{{/each}}", LF));
        assertEquals(ExitCode.REPORT_FAILURE, failure.exitCode());
        assertEquals("Template t.csv.tmpl could not be filled: line 2, {{CO:0.00}}, row 1: a format is only for numbers"
                + " and dates", failure.getMessage());
    }

    @Test
    void aBrokenTemplateIsInvalid() {
        ReportException failure = assertThrows(ReportException.class, () -> fill("{{#each dwp}}\nx", LF));
        assertEquals(ExitCode.INVALID, failure.exitCode());
        assertEquals("Template t.csv.tmpl has mistakes:" + System.lineSeparator() + "  - line 1: {{#each dwp}} has no {{/each}}",
                failure.getMessage());
    }

    @SafeVarargs
    private void rows(String dataset, Map<String, Object>... rows) {
        datasets.put(dataset, Arrays.asList(rows));
    }

    private static Map<String, Object> row(Object... namesAndValues) {
        Map<String, Object> row = new LinkedHashMap<>();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            row.put((String) namesAndValues[i], namesAndValues[i + 1]);
        }
        return row;
    }

    private String fill(String template, Csv csv) throws Exception {
        return new String(bytes(template, csv), csv.encoding().charset());
    }

    private byte[] bytes(String template, Csv csv) throws Exception {
        List<Dataset> list = datasets.keySet().stream()
                .map(name -> new Dataset(name, name + ".sql", null, name.equals("totals") ? Shape.ROW : Shape.ROWS)).toList();
        ReportDefinition report = new ReportDefinition("R", "finance", "DB", TestSettings.DATABASE,
                List.of(input("REPORT_YEAR", ParameterType.INTEGER)), list,
                new ReportDefinition.Output(ReportDefinition.OutputType.CSV, "t.csv.tmpl", "r.csv", 100,
                        ReportDefinition.WhenEmpty.PRODUCE, new ReportDefinition.TextFormats("dd.MM.yyyy", "yyyy-MM-dd HH:mm:ss",
                        "HH:mm:ss"), csv),
                new ReportDefinition.Destination("OUT", null));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new CsvTemplateWriter(name -> template.getBytes(StandardCharsets.UTF_8))
                .write(report, new HashMap<>(parameters), datasets, out);
        return out.toByteArray();
    }
}
