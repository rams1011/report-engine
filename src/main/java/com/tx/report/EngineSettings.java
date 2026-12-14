package com.tx.report;

import com.tx.report.run.ReportException;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;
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
 * @param database          how every report uses its databases, unless its own {@code database:} block says otherwise
 */
@ConfigurationProperties("report")
public record EngineSettings(String env, Path definitionsFolder, Map<String, Database> datasources,
                             Map<String, Destination> destinations, Map<String, String> parameters,
                             DatabaseSettings database) {

    private static final String DATABASE = "report.database.";
    private static final Pattern PASSWORD_IN_URL = Pattern.compile(".*;\\s*(password|pwd)\\s*=.*");

    public EngineSettings {
        if (database == null) {
            throw new IllegalArgumentException("report.database is not set");
        }
        List<String> tooShort = database.tooShort(DATABASE + "connection-timeout", DATABASE + "query-timeout",
                DATABASE + "check-timeout");
        if (!tooShort.isEmpty()) {
            throw new IllegalArgumentException(String.join(", ", tooShort) + " must be set and at least "
                    + DatabaseSettings.MIN_TIMEOUT.toSeconds() + "s");
        }
        datasources = datasources == null ? Map.of() : Map.copyOf(datasources);
        destinations = destinations == null ? Map.of() : Map.copyOf(destinations);
        parameters = parameters == null ? Map.of() : Map.copyOf(parameters);
        datasources.forEach((name, source) -> {
            if (Text.isBlank(source.url())) {
                throw new IllegalArgumentException("report.datasources." + name + ".url is not set");
            }
            if (PASSWORD_IN_URL.matcher(source.url().toLowerCase(Locale.ROOT)).matches()) {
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
