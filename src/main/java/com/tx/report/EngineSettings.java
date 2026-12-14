package com.tx.report;

import com.tx.report.run.ReportException;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.InvalidPathException;
import java.time.Duration;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * The settings of this environment ({@code report.*}): {@code config\application.yaml}, then
 * {@code config\application-<environment>.yaml}.
 *
 * @param env               the environment, such as {@code uat}; from {@code REPORT_ENV}
 * @param definitionsFolder holds the report files, their SQL and templates, in folders of any depth, when these are files
 * @param datasources       real databases by the logical names that report definitions use
 * @param destinations      real folders by the logical names that report definitions use
 * @param parameters        values of {@code environment} parameters by name
 * @param connections       how long the engine waits for a database
 */
@ConfigurationProperties("report")
public record EngineSettings(String env, Path definitionsFolder, Map<String, Database> datasources,
                             Map<String, Destination> destinations, Map<String, String> parameters,
                             Connections connections) {

    private static final Pattern PASSWORD_IN_URL = Pattern.compile(".*;\\s*(password|pwd)\\s*=.*");

    public EngineSettings {
        if (connections == null) {
            throw new IllegalArgumentException("report.connections is not set");
        }
        connections.check();
        datasources = datasources == null ? Map.of() : Map.copyOf(datasources);
        destinations = destinations == null ? Map.of() : Map.copyOf(destinations);
        parameters = parameters == null ? Map.of() : Map.copyOf(parameters);
        datasources.forEach((name, database) -> {
            if (Text.isBlank(database.url())) {
                throw new IllegalArgumentException("report.datasources." + name + ".url is not set");
            }
            if (PASSWORD_IN_URL.matcher(database.url().toLowerCase(Locale.ROOT)).matches()) {
                throw new IllegalArgumentException("report.datasources." + name + ".url must not contain a password");
            }
        });
        destinations.forEach((name, destination) -> destination.check("report.destinations." + name + ".folder"));
    }

    /**
     * The setting with this name, from a map such as {@link #datasources()}.
     *
     * @param missing the message if there is none, such as {@code This server has no data source X}
     * @throws ReportException with exit code 3, which names the settings there are
     */
    public static <T> T named(Map<String, T> settings, String name, String missing) {
        T found = settings.get(name);
        if (found == null) {
            throw ReportException.invalid(missing + "; its settings contain " + new TreeSet<>(settings.keySet()));
        }
        return found;
    }

    /** For the stores that read files. */
    public Path requiredDefinitionsFolder() {
        if (definitionsFolder == null) {
            throw new IllegalArgumentException("report.definitions-folder is not set");
        }
        return definitionsFolder.toAbsolutePath().normalize();
    }

    /**
     * @param timeout      the longest wait for a connection before a run fails as temporary, such as {@code 15s}
     * @param checkTimeout the longest wait for a database to answer the configuration check, such as {@code 10s}
     */
    public record Connections(Duration timeout, Duration checkTimeout) {

        private void check() {
            if (timeout == null || timeout.isNegative() || timeout.isZero()) {
                throw new IllegalArgumentException("report.connections.timeout must be set and more than 0");
            }
            if (checkTimeout == null || checkTimeout.isNegative() || checkTimeout.isZero()) {
                throw new IllegalArgumentException("report.connections.check-timeout must be set and more than 0");
            }
        }
    }

    /** @param url JDBC address; for SQL Server with {@code integratedSecurity=true} */
    public record Database(String url) {
    }

    /** @param folder complete path, such as {@code D:/reports/dia} or {@code //server/share/dia} */
    public record Destination(String folder) {

        public Path path() {
            return Path.of(folder).normalize();
        }

        private void check(String setting) {
            if (Text.isBlank(folder)) {
                throw new IllegalArgumentException(setting + " is not set");
            }
            try {
                if (Path.of(folder).isAbsolute()) {
                    return;
                }
            } catch (InvalidPathException invalid) {
                throw new IllegalArgumentException(setting + " is not a folder: " + invalid.getMessage(), invalid);
            }
            // Otherwise it would depend on the folder the job is started from.
            throw new IllegalArgumentException(setting + " must be a complete path, but is '" + folder + "'");
        }
    }
}
