package com.tx.report.parameter;

import com.tx.report.definition.ReportDefinition;

import java.util.Map;

/** Gets the value of a {@code lookup} parameter from a database. */
public interface LookupQuery {

    /**
     * @param earlier the parameters above this one, which its query may use
     * @return the one value the query gives, never {@code null}
     * @throws IllegalArgumentException              if the query does not give exactly one value
     * @throws com.tx.report.run.ReportException if the query fails
     */
    Object find(ReportDefinition report, ReportDefinition.Parameter parameter, Map<String, Object> earlier);
}
