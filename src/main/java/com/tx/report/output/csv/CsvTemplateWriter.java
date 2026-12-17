package com.tx.report.output.csv;

import com.tx.report.data.QueryRows;
import com.tx.report.definition.ReportDefinition;
import com.tx.report.definition.ResourceStore;
import com.tx.report.output.ReportWriter;
import com.tx.report.run.ExitCode;
import com.tx.report.run.ReportException;
import com.tx.template.csv.CsvTable;
import com.tx.template.csv.CsvTemplateEngine;
import com.tx.template.csv.CsvTemplateOptions;
import com.tx.template.exception.TemplateException;
import com.tx.template.exception.TemplateSyntaxException;
import org.springframework.stereotype.Component;

import java.io.OutputStream;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Writes a CSV report. With a template, the template is filled and a name that is not in the data is an error. Without
 * one, the report's one dataset is written as a header with the query's columns and a line per row.
 */
@Component
class CsvTemplateWriter implements ReportWriter {

    private final ResourceStore resources;

    /** Creates the writer with the store that holds the templates. */
    CsvTemplateWriter(ResourceStore resources) {
        this.resources = resources;
    }

    @Override
    public ReportDefinition.OutputType type() {
        return ReportDefinition.OutputType.CSV;
    }

    @Override
    public void write(ReportDefinition report, Map<String, Object> parameters,
                      Map<String, List<Map<String, Object>>> datasets, OutputStream file) {
        ReportDefinition.Output output = report.output();
        if (output.template() == null) {
            writeRows(report, datasets, file);
            return;
        }
        try {
            CsvTemplateEngine.render(resources.readText(output.template()), file,
                    ReportWriter.templateData(report, parameters, datasets), options(output));
        } catch (TemplateSyntaxException mistakes) {
            // Checked with the definition; the file may have changed since.
            throw ReportException.invalid("Template " + output.template() + " has mistakes", mistakes.problems());
        } catch (TemplateException failure) {
            throw new ReportException(ExitCode.REPORT_FAILURE,
                    "Template " + output.template() + " could not be filled: " + failure.getMessage(), failure);
        }
    }

    /** Writes the report's one dataset as it is; the definition check makes sure there is exactly one, from a query. */
    private static void writeRows(ReportDefinition report, Map<String, List<Map<String, Object>>> datasets,
                                  OutputStream file) {
        ReportDefinition.Dataset dataset = report.datasets().get(0);
        List<Map<String, Object>> rows = datasets.getOrDefault(dataset.name(), List.of());
        List<String> columns = rows instanceof QueryRows query ? query.columns()
                : rows.isEmpty() ? List.of() : new ArrayList<>(rows.get(0).keySet());
        if (columns.isEmpty()) {
            // Only when the configuration is checked: there is no query result, so nothing to write.
            return;
        }
        try {
            CsvTable.write(columns, rows, file, options(report.output()));
        } catch (TemplateException failure) {
            throw new ReportException(ExitCode.REPORT_FAILURE,
                    "Dataset " + dataset.name() + " could not be written as CSV: " + failure.getMessage(), failure);
        }
    }

    /** Returns the template engine's settings for the report's CSV settings, in strict mode. */
    private static CsvTemplateOptions options(ReportDefinition.Output output) {
        ReportDefinition.Csv csv = output.csvOrDefault();
        ReportDefinition.TextFormats formats = output.textFormats();
        return CsvTemplateOptions.defaults()
                .delimiter(csv.delimiter().character())
                .charset(csv.encoding().charset())
                .bom(csv.bom())
                .lineSeparator(csv.lineEnding().text())
                .protectFormulas(csv.protectFormulas())
                .strict(true)
                .textFormats(DateTimeFormatter.ofPattern(formats.date()), DateTimeFormatter.ofPattern(formats.dateTime()),
                        DateTimeFormatter.ofPattern(formats.time()));
    }
}
