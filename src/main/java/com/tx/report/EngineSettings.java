package com.tx.report;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;

/**
 * The settings of this environment ({@code report.*}): {@code config\application.yaml}, then
 * {@code config\application-<environment>.yaml}.
 *
 * @param env               the environment, such as {@code uat}; from {@code REPORT_ENV}
 * @param definitionsFolder holds the report files, their SQL and templates, in folders of any depth, when these are files
 * @param datasources       real databases by the logical names that report definitions use
 * @param destinations      real folders by the logical names that report definitions use
 * @param parameters        values of {@code environment} parameters by name
 */
@ConfigurationProperties("report")
public record EngineSettings(String env, Path definitionsFolder, Map<String, Database> datasources,
                             Map<String, Destination> destinations, Map<String, String> parameters) {

    public EngineSettings {
        datasources = datasources == null ? Map.of() : Map.copyOf(datasources);
        destinations = destinations == null ? Map.of() : Map.copyOf(destinations);
        parameters = parameters == null ? Map.of() : Map.copyOf(parameters);
        datasources.forEach((name, database) -> {
            if (database.url() == null || database.url().isBlank()) {
                throw new IllegalArgumentException("report.datasources." + name + ".url is not set");
            }
            if (database.url().toLowerCase(Locale.ROOT).matches(".*;\\s*(password|pwd)\\s*=.*")) {
                throw new IllegalArgumentException("report.datasources." + name + ".url must not contain a password");
            }
        });
        destinations.forEach((name, destination) -> destination.check("report.destinations." + name + ".folder"));
    }

    /** For the stores that read files. */
    public Path requiredDefinitionsFolder() {
        if (definitionsFolder == null) {
            throw new IllegalArgumentException("report.definitions-folder is not set");
        }
        return definitionsFolder.toAbsolutePath().normalize();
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
            if (folder == null || folder.isBlank()) {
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
