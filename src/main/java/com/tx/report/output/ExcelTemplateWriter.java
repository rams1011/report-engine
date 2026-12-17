package com.tx.report.output;

import com.tx.report.definition.ReportDefinition;
import com.tx.report.definition.ResourceStore;
import com.tx.report.run.ExitCode;
import com.tx.report.run.ReportException;
import com.tx.template.exception.TemplateException;
import com.tx.template.exception.TemplateSyntaxException;
import com.tx.template.excel.ExcelTemplateEngine;
import com.tx.template.excel.ExcelTemplateOptions;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.OutputStream;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

/**
 * Writes an Excel report by filling its template with {@code {{PARAMETER}}} and {@code {{dataset.COLUMN}}} values.
 * A name in the template that is not in the data is an error, never a blank cell.
 */
@Component
class ExcelTemplateWriter implements ReportWriter {

    private final ResourceStore resources;

    /** Creates the writer with the store that holds the templates. */
    ExcelTemplateWriter(ResourceStore resources) {
        this.resources = resources;
    }

    @Override
    public ReportDefinition.OutputType type() {
        return ReportDefinition.OutputType.EXCEL;
    }

    @Override
    public void write(ReportDefinition report, Map<String, Object> parameters,
                      Map<String, List<Map<String, Object>>> datasets, OutputStream file) {
        Map<String, Object> data = ReportWriter.templateData(report, parameters, datasets);
        ReportDefinition.Output output = report.output();
        ReportDefinition.TextFormats formats = output.textFormats();
        ExcelTemplateOptions options = ExcelTemplateOptions.defaults()
                .strict(true)
                .textFormats(DateTimeFormatter.ofPattern(formats.date()), DateTimeFormatter.ofPattern(formats.dateTime()),
                        DateTimeFormatter.ofPattern(formats.time()));
        try {
            ExcelTemplateEngine.render(new ByteArrayInputStream(resources.read(output.template())), file, data, options);
        } catch (TemplateSyntaxException mistakes) {
            throw ReportException.invalid("Template " + output.template() + " has mistakes", mistakes.problems());
        } catch (TemplateException failure) {
            throw new ReportException(ExitCode.REPORT_FAILURE,
                    "Template " + output.template() + " could not be filled: " + failure.getMessage(), failure);
        }
    }
}
