package com.tx.report.data;

import com.tx.report.definition.ReportDefinition;
import com.tx.report.definition.ResourceStore;
import com.tx.report.parameter.LookupQuery;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.util.Map;

@Component
class DatabaseLookupQuery implements LookupQuery {

    private final ReportConnections connections;
    private final DatasetReader reader;
    private final ResourceStore resources;

    DatabaseLookupQuery(ReportConnections connections, DatasetReader reader, ResourceStore resources) {
        this.connections = connections;
        this.reader = reader;
        this.resources = resources;
    }

    @Override
    public Object find(ReportDefinition report, ReportDefinition.Parameter parameter, Map<String, Object> earlier) {
        DataSource dataSource = connections.get(report.datasourceOf(parameter), report);
        String sql = resources.readText(parameter.query());
        try {
            return reader.readValue(dataSource, "lookup " + parameter.name(), sql, earlier, report.queryTimeoutSeconds());
        } catch (IllegalArgumentException notOneValue) {
            throw new IllegalArgumentException(parameter.query() + " " + notOneValue.getMessage(), notOneValue);
        }
    }
}
