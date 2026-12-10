package com.tx.report.data;

import com.tx.report.EngineSettings;
import com.tx.report.run.ReportException;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

/** Data sources from this server's settings. Each is created the first time a report asks for it. */
@Component
class ConfiguredDataSources implements DataSourceProvider {

    private static final long CONNECTION_TIMEOUT_MS = 15_000;
    /** SQL Server's limit for an application name. */
    private static final int MAX_APPLICATION_NAME = 128;

    private final Map<String, EngineSettings.Database> databases;
    private final Map<String, HikariDataSource> open = new HashMap<>();

    ConfiguredDataSources(EngineSettings settings) {
        this.databases = settings.datasources();
    }

    @Override
    public synchronized DataSource get(String name, String reportId) {
        EngineSettings.Database database = databases.get(name);
        if (database == null) {
            throw ReportException.invalid("This server has no data source " + name
                    + "; its settings contain " + new TreeSet<>(databases.keySet()));
        }
        return open.computeIfAbsent(name, key -> new HikariDataSource(config(name, database, reportId)));
    }

    @Override
    public String describe(String name) {
        EngineSettings.Database database = databases.get(name);
        return database == null ? "unknown" : describeUrl(database.url());
    }

    /** Only the server and the database: any other part of an address could be a secret. */
    static String describeUrl(String url) {
        String[] parts = url.split(";");
        return parts[0] + Arrays.stream(parts).skip(1).map(String::strip)
                .filter(part -> part.toLowerCase(Locale.ROOT).matches("database(name)?\\s*=.*"))
                .findFirst().map(part -> ";" + part).orElse("");
    }

    static HikariConfig config(String name, EngineSettings.Database database, String reportId) {
        HikariConfig config = new HikariConfig();
        config.setPoolName(name);
        config.setJdbcUrl(database.url());
        config.setReadOnly(true);
        // One report per process, one query at a time.
        config.setMaximumPoolSize(1);
        config.setConnectionTimeout(CONNECTION_TIMEOUT_MS);
        // Connect when the first query runs, so that a failure belongs to that step.
        config.setInitializationFailTimeout(-1);
        if (database.url().startsWith("jdbc:sqlserver:")) {
            // Shows the DBA which report a query belongs to.
            String application = "report-engine:" + reportId;
            config.addDataSourceProperty("applicationName",
                    application.substring(0, Math.min(application.length(), MAX_APPLICATION_NAME)));
        }
        return config;
    }

    @PreDestroy
    synchronized void close() {
        open.values().forEach(HikariDataSource::close);
    }
}
