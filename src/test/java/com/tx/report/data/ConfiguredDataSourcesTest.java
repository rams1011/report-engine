package com.tx.report.data;

import com.microsoft.sqlserver.jdbc.SQLServerConnection;
import com.tx.report.EngineSettings;
import com.zaxxer.hikari.HikariConfig;
import microsoft.sql.DateTimeOffset;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What can be checked for SQL Server without a server. */
class ConfiguredDataSourcesTest {

    @Test
    void sqlServerSeesWhichReportIsRunning() {
        HikariConfig config = ConfiguredDataSources.config("DB",
                new EngineSettings.Database("jdbc:sqlserver://db;databaseName=policy;integratedSecurity=true"), "SALES");
        assertEquals("report-engine:SALES", config.getDataSourceProperties().get("applicationName"));
        assertTrue(config.isReadOnly());
    }

    @Test
    void aSnapshotNeverLocksSqlServerTables() {
        assertEquals(SQLServerConnection.TRANSACTION_SNAPSHOT, ReportConnections.isolation("jdbc:sqlserver://db;databaseName=policy"));
    }

    @Test
    void sqlServerDateTimeOffsetBecomesAStandardJavaDate() {
        OffsetDateTime value = OffsetDateTime.parse("2026-10-31T14:30:00+05:30");
        assertEquals(value, DatasetReader.plain(DateTimeOffset.valueOf(value)));
    }
}
