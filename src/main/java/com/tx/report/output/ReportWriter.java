package com.tx.report.output;

import com.tx.report.definition.ReportDefinition;
import com.tx.report.run.ReportException;

import java.io.IOException;
import java.io.OutputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Writes a report in one output type. */
public interface ReportWriter {

    /** Returns the output type this writer writes. */
    ReportDefinition.OutputType type();

    /**
     * Finds the writer for an output type.
     *
     * @param writers every writer
     * @param type    the report's output type
     * @return the writer
     * @throws com.tx.report.run.ReportException with exit code 3 if no writer writes that type
     */
    static ReportWriter of(List<ReportWriter> writers, ReportDefinition.OutputType type) {
        return writers.stream().filter(writer -> writer.type() == type).findFirst()
                .orElseThrow(() -> ReportException.invalid("Output type " + type + " is not supported"));
    }

    /**
     * Builds the data a template is filled from.
     *
     * @param report     the report
     * @param parameters the parameter values by name
     * @param datasets   the rows by dataset name
     * @return each parameter by name, and each dataset by name as its rows, or as its one row (or {@code null}) for
     *         shape {@code row}
     */
    static Map<String, Object> templateData(ReportDefinition report, Map<String, Object> parameters,
                                            Map<String, List<Map<String, Object>>> datasets) {
        Map<String, Object> data = new LinkedHashMap<>(parameters);
        for (ReportDefinition.Dataset dataset : report.datasets()) {
            List<Map<String, Object>> rows = datasets.getOrDefault(dataset.name(), List.of());
            boolean single = dataset.shape() == ReportDefinition.Shape.ROW;
            data.put(dataset.name(), !single ? rows : rows.isEmpty() ? null : rows.get(0));
        }
        return data;
    }

    /**
     * Writes the report file.
     *
     * @param report     the report
     * @param parameters typed values by name
     * @param datasets   rows by dataset name; one with shape {@code row} has one row, or none when a template is
     *                   only checked
     * @param file       stream of the file to write
     * @throws IOException                       if the file cannot be written
     * @throws com.tx.report.run.ReportException if the report cannot be produced
     */
    void write(ReportDefinition report, Map<String, Object> parameters,
               Map<String, List<Map<String, Object>>> datasets, OutputStream file) throws IOException;
}
