package com.tx.report.data;

import java.util.AbstractList;
import java.util.List;
import java.util.Map;

/**
 * The rows of a query, each by column label, with the query's columns in their order. The columns are known even
 * when there are no rows, so a CSV file without a template still gets its header.
 */
public final class QueryRows extends AbstractList<Map<String, Object>> {

    private final List<String> columns;
    private final List<Map<String, Object>> rows;

    QueryRows(List<String> columns, List<Map<String, Object>> rows) {
        this.columns = List.copyOf(columns);
        this.rows = rows;
    }

    /** The column labels in the query's order. */
    public List<String> columns() {
        return columns;
    }

    @Override
    public Map<String, Object> get(int index) {
        return rows.get(index);
    }

    @Override
    public int size() {
        return rows.size();
    }
}
