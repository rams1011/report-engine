package com.tx.report.data;

import com.tx.report.definition.ReportDefinition;
import com.tx.report.definition.ResourceStore;
import com.tx.report.parameter.LookupQuery;
import org.springframework.stereotype.Component;

import java.util.Map;

@Component
class DatabaseLookupQuery implements LookupQuery {

    private final DatasetReader reader;
    private final ResourceStore resources;

    DatabaseLookupQuery(DatasetReader reader, ResourceStore resources) {
        this.reader = reader;
        this.resources = resources;
    }

    @Override
    public Object find(ReportDefinition report, ReportDefinition.Parameter parameter, Map<String, Object> earlier) {
        try {
            return reader.readValue(new DatasetReader.Query(report, "lookup " + parameter.name(), report.datasourceOf(parameter),
                    parameter.query(), resources.readText(parameter.query()), earlier));
        } catch (IllegalArgumentException notOneValue) {
            throw new IllegalArgumentException(parameter.query() + " " + notOneValue.getMessage(), notOneValue);
        }
    }
}
