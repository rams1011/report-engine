package com.tx.report.data;

import com.tx.report.definition.ReportDefinition;
import com.tx.report.definition.ResourceStore;
import com.tx.report.parameter.LookupQuery;
import com.tx.report.parameter.ParameterSource;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.stream.Collectors;

@Component
class DatabaseLookupQuery implements LookupQuery {

    private final DatasetReader reader;
    private final ResourceStore resources;

    DatabaseLookupQuery(DatasetReader reader, ResourceStore resources) {
        this.reader = reader;
        this.resources = resources;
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
                    parameter.query(), resources.readText(parameter.query()), earlier));
        } catch (IllegalArgumentException notOneValue) {
            throw new IllegalArgumentException(parameter.query() + " " + notOneValue.getMessage(), notOneValue);
        }
    }
}
