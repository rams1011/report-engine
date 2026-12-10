package com.tx.report.output;

import com.tx.report.definition.ReportDefinition;
import com.tx.report.run.ReportException;

import java.io.IOException;
import java.io.OutputStream;
import java.util.List;
import java.util.Map;

/** Writes a report in one output type. */
public interface ReportWriter {

    ReportDefinition.OutputType type();

    static ReportWriter of(List<ReportWriter> writers, ReportDefinition.OutputType type) {
        return writers.stream().filter(writer -> writer.type() == type).findFirst()
                .orElseThrow(() -> ReportException.invalid("Output type " + type + " is not supported"));
    }

    /**
     * @param parameters typed values by name
     * @param datasets   rows by dataset name. One with shape {@code row} has one row, or none when a template is
     *                   only checked
     * @throws com.tx.report.run.ReportException if the report can't be written
     */
    void write(ReportDefinition report, Map<String, Object> parameters,
               Map<String, List<Map<String, Object>>> datasets, OutputStream file) throws IOException;
}
