package com.tx.report.output.csv;

import com.tx.report.definition.ReportDefinition;
import com.tx.report.definition.ResourceStore;
import com.tx.report.output.ReportWriter;
import com.tx.report.run.ExitCode;
import com.tx.report.run.ReportException;
import com.tx.template.csv.CsvTemplateEngine;
import com.tx.template.csv.CsvTemplateOptions;
import com.tx.template.exception.TemplateException;
import com.tx.template.exception.TemplateSyntaxException;
import org.springframework.stereotype.Component;

import java.io.OutputStream;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

/**
 * Fills a CSV template with the template engine. A name in the template that is not in the data is an error, never
 * an empty field.
 */
@Component
class CsvTemplateWriter implements ReportWriter {

    private final ResourceStore resources;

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
