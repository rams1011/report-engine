package com.tx.report.data;

import com.microsoft.sqlserver.jdbc.SQLServerConnection;
import com.tx.report.DatabaseSettings;
import com.tx.report.EngineSettings;
import com.tx.report.ReportEngineApplication;
import com.tx.report.TestSettings;
import com.tx.report.definition.ReportDefinition;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import microsoft.sql.DateTimeOffset;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Tests the data source settings that can be checked without a SQL Server. */
class ConfiguredDataSourcesTest {

    private static final String REPORT_ID = "QUICKSOLVER_ALL7_YTD";
    private static final String H2_NAME = "DB";
    /** Never connected to: the pool connects with the first query. */
    private static final String H2_URL = "jdbc:h2:mem:timeouts";

    @Test
    void sqlServerSeesWhichReportIsRunning() {
        HikariConfig config = ConfiguredDataSources.config("DB",
                new EngineSettings.Database("jdbc:sqlserver://db;databaseName=policy;integratedSecurity=true", null, null),
                TestSettings.DATABASE.connectionTimeout(), REPORT_ID);
        assertEquals(ReportEngineApplication.NAME + ":" + REPORT_ID, config.getDataSourceProperties().get("applicationName"));
        assertEquals(TestSettings.DATABASE.connectionTimeout().toMillis(), config.getConnectionTimeout());
        assertTrue(config.isReadOnly());
    }

    @Test
    void aSnapshotNeverLocksSqlServerTables() {
        assertEquals(SQLServerConnection.TRANSACTION_SNAPSHOT, ReportConnections.isolation("jdbc:sqlserver://db;databaseName=policy"));
    }

    @Test
    void theLogShowsOnlyTheServerAndDatabaseOfAnAddress() {
        assertEquals("jdbc:sqlserver://db:1433;databaseName=policy", ConfiguredDataSources.describeUrl(
                "jdbc:sqlserver://db:1433;user=x;trustStorePassword=secret; databaseName=policy;integratedSecurity=true"));
        assertEquals("jdbc:h2:mem:policy", ConfiguredDataSources.describeUrl("jdbc:h2:mem:policy;MODE=MSSQLServer"));
    }

    @Test
    void sqlServerDateTimeOffsetBecomesAStandardJavaDate() {
        OffsetDateTime value = OffsetDateTime.parse("2026-10-31T14:30:00-05:00");
        assertEquals(value, DatasetReader.plain(DateTimeOffset.valueOf(value)));
    }

    @Test
    void eachReportGetsItsOwnConnectionTimeout() {
        Duration longer = TestSettings.DATABASE.connectionTimeout().multipliedBy(2);
        ConfiguredDataSources dataSources = new ConfiguredDataSources(new EngineSettings(TestSettings.ENVIRONMENT, null,
                Map.of(H2_NAME, new EngineSettings.Database(H2_URL, null, null)), Map.of(), List.of(), Map.of(), TestSettings.DATABASE, Map.of()));
        try {
            HikariDataSource standard = (HikariDataSource) dataSources.get(H2_NAME, report(DatabaseSettings.NONE));
            HikariDataSource own = (HikariDataSource) dataSources.get(H2_NAME,
                    report(new DatabaseSettings(longer, null, null, null)));
            assertEquals(TestSettings.DATABASE.connectionTimeout().toMillis(), standard.getConnectionTimeout());
            assertEquals(longer.toMillis(), own.getConnectionTimeout());
            assertSame(standard, dataSources.get(H2_NAME, report(DatabaseSettings.NONE)), "one pool per timeout");
        } finally {
            dataSources.close();
        }
    }

    /** Returns a report with its own database settings, as the definition store gives it. */
    private static ReportDefinition report(DatabaseSettings own) {
        return new ReportDefinition(REPORT_ID, "o", H2_NAME, TestSettings.DATABASE.overriddenBy(own),
                List.of(), List.of(), null, null);
    }
}
