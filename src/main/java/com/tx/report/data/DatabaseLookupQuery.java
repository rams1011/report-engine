package com.tx.report.data;

import com.tx.report.definition.ReportDefinition;
import com.tx.report.parameter.LookupQuery;
import com.tx.report.parameter.ParameterSource;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.stream.Collectors;

@Component
/** Runs a lookup parameter's query on its database. */
class DatabaseLookupQuery implements LookupQuery {

    private final DatasetReader reader;

    /** Creates the lookup with the reader that runs queries. */
    DatabaseLookupQuery(DatasetReader reader) {
        this.reader = reader;
    }

    @Override
    public Row find(ReportDefinition report, ReportDefinition.Parameter parameter, Map<String, Object> earlier) {
        // Named after every parameter it fills, as it runs only once for all of them.
        String names = report.parameters().stream()
                .filter(p -> p.source() == ParameterSource.LOOKUP && parameter.query().equals(p.query())
                        && report.datasourceOf(parameter).equals(report.datasourceOf(p)))
                .map(ReportDefinition.Parameter::name)
                .collect(Collectors.joining(", "));
        try {
            return reader.readRow(new DatasetReader.Query(report, "lookup " + names, report.datasourceOf(parameter),
                    parameter.query(), earlier));
        } catch (IllegalArgumentException notOneValue) {
            throw new IllegalArgumentException(parameter.query() + " " + notOneValue.getMessage(), notOneValue);
        }
    }
}
