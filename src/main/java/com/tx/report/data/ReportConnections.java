package com.tx.report.data;

import com.microsoft.sqlserver.jdbc.SQLServerConnection;
import com.tx.report.definition.ReportDefinition;
import jakarta.annotation.PreDestroy;
import org.springframework.jdbc.datasource.AbstractDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;

/**
 * Gives a report's queries their databases. With {@code snapshot: true}, all queries on one data source share one
 * transaction that sees the data as it was when the first query started.
 */
@Component
public class ReportConnections {

    private final DataSourceProvider dataSources;
    private final Map<String, Snapshot> snapshots = new HashMap<>();

    /** Creates the connections for one run. */
    ReportConnections(DataSourceProvider dataSources) {
        this.dataSources = dataSources;
    }

    /**
     * Returns the database for a logical name, shared within the run when the report uses a snapshot.
     *
     * @param name   the logical name used in the definition
     * @param report the report
     * @return the database
     */
    public synchronized DataSource get(String name, ReportDefinition report) {
        DataSource dataSource = dataSources.get(name, report);
        return report.database().isSnapshot() ? snapshots.computeIfAbsent(name, key -> new Snapshot(dataSource)) : dataSource;
    }

    /** Ends the snapshots as soon as everything is read, because the database keeps old data for them. */
    @PreDestroy
    public synchronized void release() {
        snapshots.values().forEach(Snapshot::close);
        snapshots.clear();
    }

    /** A snapshot's one connection, opened for the first query so a failure to connect belongs to that query. */
    private static final class Snapshot extends AbstractDataSource {

        private final DataSource target;
        private SingleConnectionDataSource held;

        /** Wraps the database's data source. */
        Snapshot(DataSource target) {
            this.target = target;
        }

        @Override
        public Connection getConnection() throws SQLException {
            if (held == null) {
                Connection connection = target.getConnection();
                try {
                    // The level first: SQL Server does not allow a change to SNAPSHOT inside a transaction.
                    connection.setTransactionIsolation(isolation(connection.getMetaData().getURL()));
                    connection.setAutoCommit(false);
                } catch (SQLException failure) {
                    connection.close();
                    throw failure;
                }
                held = new SingleConnectionDataSource(connection, true);
            }
            return held.getConnection();
        }

        @Override
        public Connection getConnection(String username, String password) {
            throw new UnsupportedOperationException();
        }

        /** Returns the connection to the pool, which rolls the transaction back. */
        void close() {
            if (held != null) {
                held.destroy();
            }
        }
    }

    /**
     * Returns the isolation level for a snapshot: SNAPSHOT on SQL Server, where SERIALIZABLE would lock what it reads,
     * and SERIALIZABLE elsewhere.
     */
    static int isolation(String url) {
        return ConfiguredDataSources.isSqlServer(url) ? SQLServerConnection.TRANSACTION_SNAPSHOT : Connection.TRANSACTION_SERIALIZABLE;
    }
}
