package com.tx.report.parameter;

import com.tx.report.definition.ReportDefinition;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/** Gets the row of a {@code lookup} parameter from a database. */
public interface LookupQuery {

    /**
     * The one row a lookup query gives. Lookups with the same query and database share it, and each takes the
     * column named like itself, so one query can fill several parameters.
     *
     * @param columns the column labels; with only one column its label does not matter and may be missing
     * @param values  the values, in the same order
     */
    record Row(List<String> columns, List<Object> values) {

        /**
         * Returns the value for a parameter.
         *
         * @param name the parameter's name
         * @return the only value, or else the value of the column with that name; may be {@code null}
         * @throws IllegalArgumentException if there are several columns and none has that name
         */
        public Object valueFor(String name) {
            if (values.size() == 1) {
                return values.get(0);
            }
            int column = IntStream.range(0, columns.size())
                    .filter(i -> name.equalsIgnoreCase(columns.get(i)))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("gives the columns " + String.join(", ", columns)
                            + ", but none is called " + name + "; name it with AS " + name + ", or give one column only"));
            return values.get(column);
        }
    }

    /**
     * Runs a lookup parameter's query.
     *
     * @param report    the report the parameter belongs to
     * @param parameter the lookup parameter
     * @param earlier   the parameters above this one, which its query may use
     * @return the one row the query gives
     * @throws IllegalArgumentException          if the query does not give exactly one row
     * @throws com.tx.report.run.ReportException if the query fails
     */
    Row find(ReportDefinition report, ReportDefinition.Parameter parameter, Map<String, Object> earlier);
}
