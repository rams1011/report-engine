package com.tx.report.data;

import com.tx.report.definition.ReportDefinition;
import com.tx.report.definition.SqlText;
import com.tx.report.parameter.ParameterLog;
import com.tx.report.run.ExitCode;
import com.tx.report.run.ReportException;
import com.tx.report.run.RunLog;
import microsoft.sql.DateTimeOffset;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Runs a query and reads all its rows. Logs the SQL and its values first, so that a failed query is in the log too. */
@Component
public class DatasetReader {

    private static final Logger log = LoggerFactory.getLogger(DatasetReader.class);

    private final DataSourceProvider dataSources;
    private final ReportConnections connections;

    DatasetReader(DataSourceProvider dataSources, ReportConnections connections) {
        this.dataSources = dataSources;
        this.connections = connections;
    }

    /**
     * @param what       for messages, such as {@code dataset sales}
     * @param datasource logical name of the database
     * @param file       where the SQL comes from
     * @param sql        with {@code :NAME} for each parameter; values are bound, never put into the text
     * @param values     typed parameter values by name
     */
    public record Query(ReportDefinition report, String what, String datasource, String file, String sql,
                        Map<String, Object> values) {
    }

    /**
     * @param maxRows the most rows there may be; reading stops at the first one too many
     * @param tooMany the message for more rows than that
     * @return the rows in the query's order, each by column label
     */
    public List<Map<String, Object>> read(Query query, int maxRows, String tooMany) {
        long started = System.nanoTime();
        return run(query, maxRows, rows -> {
            List<String> columns = columns(rows.getMetaData(), query.what());
            List<Map<String, Object>> result = readRows(rows, columns, maxRows, tooMany);
            log.info("{}: {} rows in {} s. Columns: {}", StringUtils.capitalize(query.what()), result.size(),
                    RunLog.seconds(started), String.join(", ", columns));
            return result;
        });
    }

    /**
     * Runs a query that gives one value, so its column needs no name: {@code SELECT MAX(closed_on) FROM period}.
     *
     * @throws IllegalArgumentException if it does not give exactly one value
     */
    Object readValue(Query query) {
        long started = System.nanoTime();
        Object value = run(query, 1, DatasetReader::readOnlyValue);
        log.info("{}: found in {} s", StringUtils.capitalize(query.what()), RunLog.seconds(started));
        return value;
    }

    private <T> T run(Query query, int maxRows, ResultSetExtractor<T> extractor) {
        ReportDefinition report = query.report();
        JdbcTemplate jdbc = new JdbcTemplate(connections.get(query.datasource(), report));
        jdbc.setQueryTimeout(report.queryTimeoutSeconds());
        // One more than allowed shows that there are too many, without the database sending all of them.
        jdbc.setMaxRows(maxRows + 1);
        log.info("{}: running {} on {} ({}), at most {} s{}  With {}{}{}", StringUtils.capitalize(query.what()), query.file(),
                query.datasource(), dataSources.describe(query.datasource()), report.queryTimeoutSeconds(), System.lineSeparator(),
                ParameterLog.values(report, new SqlText(query.sql()).parameters(), query.values()), System.lineSeparator(),
                query.sql().strip().indent(4).stripTrailing());
        try {
            return new NamedParameterJdbcTemplate(jdbc).query(query.sql(), query.values(), extractor);
        } catch (DataAccessException failure) {
            boolean temporary = failure instanceof TransientDataAccessException
                    || failure instanceof RecoverableDataAccessException
                    || failure instanceof DataAccessResourceFailureException;
            throw new ReportException(temporary ? ExitCode.TEMPORARY_FAILURE : ExitCode.REPORT_FAILURE,
                    "The query of " + query.what() + " failed: " + databaseMessage(failure), failure);
        }
    }

    /** What the database itself said, without what the layers above and below it add. */
    private static String databaseMessage(DataAccessException failure) {
        String message = failure.getMessage();
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException) {
                message = cause.getMessage();
            }
        }
        return message;
    }

    private static Object readOnlyValue(ResultSet rows) throws SQLException {
        int columns = rows.getMetaData().getColumnCount();
        if (columns != 1) {
            throw new IllegalArgumentException("must give one column, but gave " + columns);
        }
        if (!rows.next()) {
            throw new IllegalArgumentException("must give one row, but gave none");
        }
        Object value = plain(JdbcUtils.getResultSetValue(rows, 1));
        if (rows.next()) {
            throw new IllegalArgumentException("must give one row, but gave several");
        }
        if (value == null) {
            throw new IllegalArgumentException("gave no value (NULL)");
        }
        return value;
    }

    private static List<Map<String, Object>> readRows(ResultSet rows, List<String> columns, int maxRows,
                                                      String tooMany) throws SQLException {
        List<Map<String, Object>> result = new ArrayList<>();
        while (rows.next()) {
            if (result.size() == maxRows) {
                throw new ReportException(ExitCode.REPORT_FAILURE, tooMany, null);
            }
            Map<String, Object> row = new LinkedHashMap<>();
            for (int i = 0; i < columns.size(); i++) {
                row.put(columns.get(i), plain(JdbcUtils.getResultSetValue(rows, i + 1)));
            }
            result.add(row);
        }
        return result;
    }

    /** A template finds a column by its name, so every column needs one of its own. */
    private static List<String> columns(ResultSetMetaData metaData, String what) throws SQLException {
        List<String> columns = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (int i = 1; i <= metaData.getColumnCount(); i++) {
            String label = JdbcUtils.lookupColumnName(metaData, i);
            if (label == null || label.isBlank()) {
                throw ReportException.invalid("Column " + i + " of " + what + " has no name; add AS NAME to the query");
            }
            if (!seen.add(label.toLowerCase(Locale.ROOT))) {
                throw ReportException.invalid("The query of " + what + " has more than one column " + label
                        + "; rename one with AS in the query");
            }
            columns.add(label);
        }
        return columns;
    }

    /** SQL Server's own date-time-offset class as the standard Java one. */
    static Object plain(Object value) {
        return value instanceof DateTimeOffset offset ? offset.getOffsetDateTime() : value;
    }
}
