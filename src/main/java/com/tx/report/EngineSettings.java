package com.tx.report;

import com.tx.report.run.ReportException;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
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
 * @param apis              web APIs by the logical names that report definitions use
 */
@ConfigurationProperties("report")
public record EngineSettings(String env, Path definitionsFolder, Map<String, Database> datasources,
                             Map<String, Destination> destinations, Map<String, String> parameters,
                             DatabaseSettings database, Map<String, Api> apis) {

    private static final String DATABASE = "report.database.";
    private static final Pattern PASSWORD_IN_URL = Pattern.compile(".*;\\s*(password|pwd)\\s*=.*");
    /** A {@code ${VARIABLE}} that Spring left as it is, because the variable is not set. */
    private static final Pattern UNSET_VARIABLE = Pattern.compile(".*\\$\\{([^}:]+).*");
    private static final Pattern INTEGRATED_SECURITY = Pattern.compile(".*;\\s*integratedsecurity\\s*=\\s*true.*");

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
        apis = apis == null ? Map.of() : Map.copyOf(apis);
        apis.forEach((name, api) -> api.check("report.apis." + name));
        datasources.forEach((name, source) -> source.check("report.datasources." + name));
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
     * A database, reached with the service account ({@code integratedSecurity=true} in the address) or with a
     * database login. The password belongs in an environment variable: {@code password: ${POLICY_DB_PASSWORD}}.
     *
     * @param url      JDBC address, without a password
     * @param username database login; {@code null} for integrated security
     * @param password the login's password; {@code null} for integrated security
     */
    public record Database(String url, String username, String password) {

        public boolean hasLogin() {
            return !Text.isBlank(username);
        }

        private void check(String setting) {
            if (Text.isBlank(url)) {
                throw new IllegalArgumentException(setting + ".url is not set");
            }
            String address = url.toLowerCase(Locale.ROOT);
            if (PASSWORD_IN_URL.matcher(address).matches()) {
                throw new IllegalArgumentException(setting + ".url must not contain a password; use " + setting + ".password");
            }
            unsetVariable(setting + ".username", username);
            unsetVariable(setting + ".password", password);
            if (Text.isBlank(username) != Text.isBlank(password)) {
                throw new IllegalArgumentException(setting + ": set both username and password, or neither");
            }
            if (hasLogin() && INTEGRATED_SECURITY.matcher(address).matches()) {
                throw new IllegalArgumentException(setting + ": use either username and password or integratedSecurity=true, not both");
            }
        }


        /** Never shows the password, wherever the settings are printed. */
        @Override
        public String toString() {
            return "Database[url=" + url + (hasLogin() ? ", username=" + username + ", password=*****" : "") + "]";
        }
    }

    private static void unsetVariable(String setting, String value) {
        Matcher unset = value == null ? null : UNSET_VARIABLE.matcher(value);
        if (unset != null && unset.matches()) {
            throw new IllegalArgumentException(setting + " uses the variable " + unset.group(1) + ", which is not set");
        }
    }

    /**
     * A web API that answers with JSON, called with HTTP Basic authentication. The password belongs in an environment
     * variable: {@code password: ${POLICY_API_PASSWORD}}.
     *
     * @param url             the address that a dataset's path is added to, such as {@code https://policy-api.example.com}
     * @param username        the login; {@code null} for an API without one
     * @param password        the login's password
     * @param connectTimeout  how long to wait for a connection; default 10 s
     * @param readTimeout     how long to wait for the whole answer; default 60 s
     * @param maxResponseSize the largest answer, which is held in memory; default 50 MB
     * @param retries         how often a call is tried again after a temporary failure; default 2
     * @param retryWait       the wait before the first retry, doubled for each one after; default 2 s
     */
    public record Api(String url, String username, String password, Duration connectTimeout, Duration readTimeout,
                      DataSize maxResponseSize, Integer retries, Duration retryWait) {

        private static final Set<String> LOCAL_HOSTS = Set.of("localhost", "127.0.0.1", "[::1]");

        public Api {
            connectTimeout = connectTimeout == null ? Duration.ofSeconds(10) : connectTimeout;
            readTimeout = readTimeout == null ? Duration.ofSeconds(60) : readTimeout;
            maxResponseSize = maxResponseSize == null ? DataSize.ofMegabytes(50) : maxResponseSize;
            retries = retries == null ? 2 : retries;
            retryWait = retryWait == null ? Duration.ofSeconds(2) : retryWait;
        }

        public boolean hasLogin() {
            return !Text.isBlank(username);
        }

        /** The address without a slash at its end, so that a path starting with one can follow. */
        public String base() {
            return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
        }

        private void check(String setting) {
            if (Text.isBlank(url)) {
                throw new IllegalArgumentException(setting + ".url is not set");
            }
            URI address;
            try {
                address = new URI(url);
            } catch (URISyntaxException invalid) {
                throw new IllegalArgumentException(setting + ".url is not an address: " + invalid.getMessage());
            }
            String scheme = address.getScheme() == null ? "" : address.getScheme().toLowerCase(Locale.ROOT);
            if (address.getHost() == null || !scheme.equals("https") && !scheme.equals("http")) {
                throw new IllegalArgumentException(setting + ".url must be a complete address such as https://api.example.com");
            }
            if (scheme.equals("http") && !LOCAL_HOSTS.contains(address.getHost().toLowerCase(Locale.ROOT))) {
                // Basic authentication sends the password with every call, readable by anyone on the way without TLS.
                throw new IllegalArgumentException(setting + ".url must start with https://; only localhost may use http");
            }
            if (address.getUserInfo() != null || address.getQuery() != null || address.getFragment() != null) {
                throw new IllegalArgumentException(setting + ".url must hold no login, ? or #; use " + setting
                        + ".username and .password, and the dataset's path");
            }
            unsetVariable(setting + ".username", username);
            unsetVariable(setting + ".password", password);
            if (Text.isBlank(username) != Text.isBlank(password)) {
                throw new IllegalArgumentException(setting + ": set both username and password, or neither");
            }
            if (connectTimeout.compareTo(Duration.ofSeconds(1)) < 0 || readTimeout.compareTo(Duration.ofSeconds(1)) < 0) {
                throw new IllegalArgumentException(setting + ": connect-timeout and read-timeout must be at least 1s");
            }
            if (maxResponseSize.toBytes() < 1 || maxResponseSize.toBytes() > Integer.MAX_VALUE - 8) {
                throw new IllegalArgumentException(setting + ".max-response-size must be from 1B to 2GB");
            }
            if (retries < 0 || retries > 5 || retryWait.isNegative()) {
                throw new IllegalArgumentException(setting + ": retries must be from 0 to 5, and retry-wait not negative");
            }
        }

        /** Never shows the password, wherever the settings are printed. */
        @Override
        public String toString() {
            return "Api[url=" + url + (hasLogin() ? ", username=" + username + ", password=*****" : "") + "]";
        }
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
