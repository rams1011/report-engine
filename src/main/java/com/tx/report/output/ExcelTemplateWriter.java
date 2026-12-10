package com.tx.report.output;

import com.tx.excel.template.ExcelTemplateEngine;
import com.tx.excel.template.ExcelTemplateOptions;
import com.tx.excel.template.exception.ExcelTemplateException;
import com.tx.report.definition.ReportDefinition;
import com.tx.report.definition.ResourceStore;
import com.tx.report.run.ExitCode;
import com.tx.report.run.ReportException;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.OutputStream;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Fills an Excel template: {@code {{PARAMETER}}} and {@code {{dataset.COLUMN}}}. A name in the template
 * that is not in the data is an error, never a blank cell.
 */
@Component
class ExcelTemplateWriter implements ReportWriter {

    private final ResourceStore resources;

    ExcelTemplateWriter(ResourceStore resources) {
        this.resources = resources;
    }

    @Override
    public ReportDefinition.OutputType type() {
        return ReportDefinition.OutputType.TEMPLATE;
    }

    @Override
    public void write(ReportDefinition report, Map<String, Object> parameters,
                      Map<String, List<Map<String, Object>>> datasets, OutputStream file) {
        Map<String, Object> data = new LinkedHashMap<>(parameters);
        for (ReportDefinition.Dataset dataset : report.datasets()) {
            List<Map<String, Object>> rows = datasets.get(dataset.name());
            boolean single = dataset.shape() == ReportDefinition.Shape.ROW;
            data.put(dataset.name(), !single ? rows : rows.isEmpty() ? null : rows.get(0));
        }
        ReportDefinition.Output output = report.output();
        ReportDefinition.TextFormats formats = output.textFormats();
        ExcelTemplateOptions options = ExcelTemplateOptions.defaults()
                .strict(true)
                .textFormats(DateTimeFormatter.ofPattern(formats.date()), DateTimeFormatter.ofPattern(formats.dateTime()),
                        DateTimeFormatter.ofPattern(formats.time()));
        try {
            ExcelTemplateEngine.render(new ByteArrayInputStream(resources.read(output.template())), file, data, options);
        } catch (ExcelTemplateException failure) {
            throw new ReportException(ExitCode.REPORT_FAILURE,
                    "Template " + output.template() + " could not be filled: " + failure.getMessage(), failure);
        }
    }
}
