package com.tx.report.data;

import com.tx.report.Text;
import com.tx.report.definition.ReportDefinition;
import com.tx.report.definition.ResourceStore;
import com.tx.report.definition.SqlSource;
import com.tx.report.definition.SqlText;
import com.tx.report.parameter.LookupQuery;
import com.tx.report.parameter.ParameterLog;
import com.tx.report.run.ExitCode;
import com.tx.report.run.ReportException;
import com.tx.report.run.RunLog;
import lombok.extern.slf4j.Slf4j;
import microsoft.sql.DateTimeOffset;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.JdbcUtils;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Runs queries and reads their rows. The SQL and its values are logged first, so a failed query is in the log too. */
@Slf4j
@Component
public class DatasetReader {

    private final DataSourceProvider dataSources;
    private final ReportConnections connections;
    private final ResourceStore resources;

    /** Creates the reader with the databases, the run's connections and the SQL files. */
    DatasetReader(DataSourceProvider dataSources, ReportConnections connections, ResourceStore resources) {
        this.dataSources = dataSources;
        this.connections = connections;
        this.resources = resources;
    }

    /**
     * A query to run.
     *
     * @param report     the report it belongs to
     * @param what       what it is, for messages, such as {@code dataset dwp}
     * @param datasource logical name of the database
     * @param source     the SQL, in a file or in the definition, with {@code :NAME} for each parameter; values are bound, never put into the text
     * @param values     typed parameter values by name
     */
    public record Query(ReportDefinition report, String what, String datasource, SqlSource source, Map<String, Object> values) {
    }

    /**
     * Runs a query and reads its rows.
     *
     * @param query   the query
     * @param maxRows the most rows there may be; reading stops at the first one too many
     * @param tooMany the message for more rows than that
     * @return the rows in the query's order, each by column label, as {@link QueryRows}, which also has the columns
     */
    public List<Map<String, Object>> read(Query query, int maxRows, String tooMany) {
        long started = System.nanoTime();
        return run(query, maxRows, rows -> {
            List<String> columns = columns(rows.getMetaData(), query.what());
            List<Map<String, Object>> result = readRows(rows, columns, maxRows, tooMany);
            log.info("{}: {} rows in {} s. Columns: {}", StringUtils.capitalize(query.what()), result.size(),
                    RunLog.seconds(started), String.join(", ", columns));
            return new QueryRows(columns, result);
        });
    }

    /**
     * Runs a query that gives one row. With one column, the column needs no name.
     *
     * @param query the query, such as {@code SELECT MAX(closed_on) FROM period}
     * @return the row
     * @throws IllegalArgumentException if it does not give exactly one row, or two columns have the same name
     */
    LookupQuery.Row readRow(Query query) {
        long started = System.nanoTime();
        LookupQuery.Row row = run(query, 1, DatasetReader::readOnlyRow);
        log.info("{}: found in {} s", StringUtils.capitalize(query.what()), RunLog.seconds(started));
        return row;
    }

    /** Logs and runs a query with its values bound, and turns database failures into report failures. */
    private <T> T run(Query query, int maxRows, ResultSetExtractor<T> extractor) {
        ReportDefinition report = query.report();
        String sql = query.source().read(resources);
        JdbcTemplate jdbc = new JdbcTemplate(connections.get(query.datasource(), report));
        jdbc.setQueryTimeout(report.database().queryTimeoutSeconds());
        // One more than allowed shows that there are too many, without the database sending all of them.
        jdbc.setMaxRows(maxRows + 1);
        log.info("{}: running {} on {} ({}), at most {} s{}  With {}{}{}", StringUtils.capitalize(query.what()), query.source(),
                query.datasource(), dataSources.describe(query.datasource()), report.database().queryTimeoutSeconds(), System.lineSeparator(),
                ParameterLog.values(report, new SqlText(sql).parameters(), query.values()), System.lineSeparator(),
                sql.strip().indent(4).stripTrailing());
        try {
            return new NamedParameterJdbcTemplate(jdbc).query(sql, query.values(), extractor);
        } catch (DataAccessException failure) {
            boolean temporary = failure instanceof TransientDataAccessException
                    || failure instanceof RecoverableDataAccessException
                    || failure instanceof DataAccessResourceFailureException;
            throw new ReportException(temporary ? ExitCode.TEMPORARY_FAILURE : ExitCode.REPORT_FAILURE,
                    "The query of " + query.what() + " failed: " + databaseMessage(failure), failure);
        }
    }

    /** Returns what the database itself said, without what the layers above and below it add. */
    private static String databaseMessage(DataAccessException failure) {
        String message = failure.getMessage();
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException) {
                message = cause.getMessage();
            }
        }
        return message;
    }

    /** Reads the one row of a lookup query; fails when there are none or several. */
    private static LookupQuery.Row readOnlyRow(ResultSet rows) throws SQLException {
        List<String> columns = labels(rows.getMetaData());
        if (columns.size() > 1) {
            Optional<String> twice = duplicate(columns);
            if (twice.isPresent()) {
                throw new IllegalArgumentException("gives the column " + twice.get() + " twice; rename one with AS");
            }
        }
        if (!rows.next()) {
            throw new IllegalArgumentException("must give one row, but gave none");
        }
        List<Object> values = values(rows, columns.size());
        if (rows.next()) {
            throw new IllegalArgumentException("must give one row, but gave several");
        }
        return new LookupQuery.Row(columns, values);
    }

    /** Reads every row by column label, failing at the first row past the limit. */
    private static List<Map<String, Object>> readRows(ResultSet rows, List<String> columns, int maxRows,
                                                      String tooMany) throws SQLException {
        List<Map<String, Object>> result = new ArrayList<>();
        while (rows.next()) {
            if (result.size() == maxRows) {
                throw new ReportException(ExitCode.REPORT_FAILURE, tooMany, null);
            }
            List<Object> values = values(rows, columns.size());
            Map<String, Object> row = new LinkedHashMap<>();
            for (int i = 0; i < columns.size(); i++) {
                row.put(columns.get(i), values.get(i));
            }
            result.add(row);
        }
        return result;
    }

    /** Returns the column labels, failing when one is missing or used twice, because templates find columns by name. */
    private static List<String> columns(ResultSetMetaData metaData, String what) throws SQLException {
        List<String> columns = labels(metaData);
        for (int i = 0; i < columns.size(); i++) {
            if (Text.isBlank(columns.get(i))) {
                throw ReportException.invalid("Column " + (i + 1) + " of " + what + " has no name; add AS NAME to the query");
            }
        }
        duplicate(columns).ifPresent(label -> {
            throw ReportException.invalid("The query of " + what + " has more than one column " + label
                    + "; rename one with AS in the query");
        });
        return columns;
    }

    /** Returns the label of each column, {@code null} for one without. */
    private static List<String> labels(ResultSetMetaData metaData) throws SQLException {
        List<String> labels = new ArrayList<>();
        for (int i = 1; i <= metaData.getColumnCount(); i++) {
            labels.add(JdbcUtils.lookupColumnName(metaData, i));
        }
        return labels;
    }

    /** Returns the first label used twice, ignoring case as templates and lookups do. */
    private static Optional<String> duplicate(List<String> labels) {
        Set<String> seen = new HashSet<>();
        return labels.stream().filter(label -> label != null && !seen.add(label.toLowerCase(Locale.ROOT))).findFirst();
    }

    /** Returns the current row's values in column order. */
    private static List<Object> values(ResultSet rows, int columns) throws SQLException {
        List<Object> values = new ArrayList<>();
        for (int i = 1; i <= columns; i++) {
            values.add(plain(JdbcUtils.getResultSetValue(rows, i)));
        }
        return values;
    }

    /**
     * Converts SQL Server's own date-time-offset class to the standard Java one.
     *
     * @param value a column value
     * @return the value, with a SQL Server {@code DateTimeOffset} as an {@code OffsetDateTime}
     */
    static Object plain(Object value) {
        return value instanceof DateTimeOffset offset ? offset.getOffsetDateTime() : value;
    }
}
