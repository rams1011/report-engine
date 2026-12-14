package com.tx.report.data;

import com.tx.report.EngineSettings;
import com.tx.report.ReportEngineApplication;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Data sources from this server's settings. Each is created the first time a report asks for it. */
@Component
class ConfiguredDataSources implements DataSourceProvider {

    /** SQL Server's limit for an application name. */
    private static final int MAX_APPLICATION_NAME = 128;
    /** One report per process, one query at a time. */
    private static final int POOL_SIZE = 1;
    /** Connect when the first query runs, so that a failure belongs to that step. */
    private static final long CONNECT_LATER = -1;
    private static final String SQL_SERVER_URL = "jdbc:sqlserver:";
    private static final String URL_SEPARATOR = ";";
    /** The parts of an address the log may show besides the server: the database's name. */
    private static final String DATABASE_PART = "database(name)?\\s*=.*";

    private final Map<String, EngineSettings.Database> databases;
    private final EngineSettings.Connections connections;
    private final Map<String, HikariDataSource> open = new HashMap<>();

    ConfiguredDataSources(EngineSettings settings) {
        this.databases = settings.datasources();
        this.connections = settings.connections();
    }

    @Override
    public synchronized DataSource get(String name, String reportId) {
        EngineSettings.Database database = EngineSettings.named(databases, name, "This server has no data source " + name);
        return open.computeIfAbsent(name, key -> new HikariDataSource(config(name, database, connections, reportId)));
    }

    @Override
    public String describe(String name) {
        EngineSettings.Database database = databases.get(name);
        return database == null ? "unknown" : describeUrl(database.url());
    }

    /** Only the server and the database: any other part of an address could be a secret. */
    static String describeUrl(String url) {
        String[] parts = url.split(URL_SEPARATOR);
        return parts[0] + Arrays.stream(parts).skip(1).map(String::strip)
                .filter(part -> part.toLowerCase(Locale.ROOT).matches(DATABASE_PART))
                .findFirst().map(part -> URL_SEPARATOR + part).orElse("");
    }

    static HikariConfig config(String name, EngineSettings.Database database, EngineSettings.Connections connections,
                               String reportId) {
        HikariConfig config = new HikariConfig();
        config.setPoolName(name);
        config.setJdbcUrl(database.url());
        config.setReadOnly(true);
        config.setMaximumPoolSize(POOL_SIZE);
        config.setConnectionTimeout(connections.timeout().toMillis());
        config.setInitializationFailTimeout(CONNECT_LATER);
        if (isSqlServer(database.url())) {
            // Shows the DBA which report a query belongs to.
            String application = ReportEngineApplication.NAME + ":" + reportId;
            config.addDataSourceProperty("applicationName",
                    application.substring(0, Math.min(application.length(), MAX_APPLICATION_NAME)));
        }
        return config;
    }

    static boolean isSqlServer(String url) {
        return url.startsWith(SQL_SERVER_URL);
    }

    @PreDestroy
    synchronized void close() {
        open.values().forEach(HikariDataSource::close);
    }
}
