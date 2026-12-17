package com.tx.report.data;

import java.util.AbstractList;
import java.util.List;
import java.util.Map;

/**
 * A query's rows by column label, with the column labels in the query's order. The labels are known even when there
 * are no rows, so a CSV file without a template still gets its header.
 */
public final class QueryRows extends AbstractList<Map<String, Object>> {

    private final List<String> columns;
    private final List<Map<String, Object>> rows;

    /**
     * Creates the rows of a query.
     *
     * @param columns the column labels in the query's order
     * @param rows    each row's values by column label
     */
    QueryRows(List<String> columns, List<Map<String, Object>> rows) {
        this.columns = List.copyOf(columns);
        this.rows = rows;
    }

    /** Returns the column labels in the query's order. */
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
