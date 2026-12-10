package com.tx.report.data;

import com.tx.report.run.ExitCode;
import com.tx.report.run.ReportException;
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

import javax.sql.DataSource;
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

/** Runs a query and reads all its rows. */
@Component
public class DatasetReader {

    /**
     * @param what       for messages, such as {@code dataset sales}
     * @param sql        with {@code :NAME} for each parameter; values are bound, never put into the text
     * @param parameters typed values by name
     * @param maxRows    the most rows there may be; reading stops at the first one too many
     * @param tooMany    the message for more rows than that
     * @return the rows in the query's order, each by column label
     */
    public List<Map<String, Object>> read(DataSource dataSource, String what, String sql,
                                          Map<String, Object> parameters, int timeoutSeconds, int maxRows, String tooMany) {
        return query(dataSource, what, sql, parameters, timeoutSeconds, maxRows, rows -> readRows(rows, what, maxRows, tooMany));
    }

    /**
     * Runs a query that gives one value, so its column needs no name: {@code SELECT MAX(closed_on) FROM period}.
     *
     * @throws IllegalArgumentException if it does not give exactly one value
     */
    Object readValue(DataSource dataSource, String what, String sql, Map<String, Object> parameters, int timeoutSeconds) {
        return query(dataSource, what, sql, parameters, timeoutSeconds, 1, DatasetReader::readOnlyValue);
    }

    private static <T> T query(DataSource dataSource, String what, String sql, Map<String, Object> parameters,
                               int timeoutSeconds, int maxRows, ResultSetExtractor<T> extractor) {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.setQueryTimeout(timeoutSeconds);
        // One more than allowed shows that there are too many, without the database sending all of them.
        jdbc.setMaxRows(maxRows + 1);
        try {
            return new NamedParameterJdbcTemplate(jdbc).query(sql, parameters, extractor);
        } catch (DataAccessException failure) {
            boolean temporary = failure instanceof TransientDataAccessException
                    || failure instanceof RecoverableDataAccessException
                    || failure instanceof DataAccessResourceFailureException;
            throw new ReportException(temporary ? ExitCode.TEMPORARY_FAILURE : ExitCode.REPORT_FAILURE,
                    "The query of " + what + " failed: " + databaseMessage(failure), failure);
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

    private static List<Map<String, Object>> readRows(ResultSet rows, String what, int maxRows,
                                                      String tooMany) throws SQLException {
        List<String> columns = columns(rows.getMetaData(), what);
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
