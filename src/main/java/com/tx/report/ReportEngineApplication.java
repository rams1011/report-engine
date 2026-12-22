package com.tx.report;

import com.tx.report.run.CommandLine;
import com.tx.report.run.ConfigurationCheck;
import com.tx.report.run.ExitCode;
import com.tx.report.run.ReportException;
import com.tx.report.run.ReportRunner;
import com.tx.report.run.RunLog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.json.JsonMapper;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/** The entry point: one process produces one report, or checks definitions, and returns an {@link ExitCode}. */
@SpringBootApplication
@ConfigurationPropertiesScan
public class ReportEngineApplication {

    /** The engine's name in Elastic, and the application name SQL Server shows for its connections. */
    public static final String NAME = "report-engine";
    /** System property with the engine's home folder, set for Spring and read back. */
    public static final String HOME_PROPERTY = "report.home";
    /** System property with the run's environment, set for Spring and read back. */
    public static final String ENVIRONMENT_PROPERTY = "report.env";
    /** The environment variable of a server that belongs to one environment. */
    public static final String ENVIRONMENT_VARIABLE = "REPORT_ENV";
    /** System property with the server's log folder, which wins over {@link #LOGS_VARIABLE}. */
    static final String LOGS_PROPERTY = "report.logs";
    /** The environment variable with the server's log folder; without it, logs are in the home folder. */
    private static final String LOGS_VARIABLE = "REPORT_LOGS";

    private static final String CONFIG_FOLDER = "config";
    private static final String LOG_FOLDER = "logs";
    private static final String LOG_EXTENSION = ".json";
    private static final String CHECK_LOG_NAME = "check-config";
    private static final String UNKNOWN_LOG_NAME = "unknown";
    /** Enough of the trace ID to tell runs of the same second apart. */
    private static final int TRACE_ID_IN_FILE_NAME = 8;
    private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    private static final String SETTINGS_PREFIX = "application-";
    private static final String SETTINGS_EXTENSION = ".yaml";
    private static final Pattern ENVIRONMENT_NAME = Pattern.compile("[a-z0-9][a-z0-9_-]*");
    /** The ECS version of the JSON log lines, as Spring Boot writes them. */
    private static final String ECS_VERSION = "8.11";

    /**
     * Runs the engine and exits with the run's exit code.
     *
     * @param args the {@code --NAME=value} arguments from Control-M
     */
    public static void main(String[] args) {
        System.exit(execute(args));
    }

    /**
     * Runs the report or the check. It never throws.
     *
     * @param args the {@code --NAME=value} arguments from Control-M
     * @return the exit code
     */
    static int execute(String... args) {
        CommandLine commandLine = CommandLine.parse(args);
        // First of all, so that errors while Spring starts carry the IDs too.
        String traceId = RunLog.start(commandLine.reportId(), commandLine.controlMOrderId());
        // A job's wrong home folder is reported by start(); the log of that goes to the server's own.
        Path home = jobHome(commandLine).orElseGet(
                () -> Path.of(System.getProperty(HOME_PROPERTY, ".")).toAbsolutePath().normalize());
        // One file per run: several processes cannot safely write to the same one.
        String logName = commandLine.checkConfig() ? CHECK_LOG_NAME
                : commandLine.reportId() == null ? UNKNOWN_LOG_NAME : commandLine.reportId();
        // A wrong log folder is reported by start() too, in the home folder's log.
        Optional<Path> logFolder = logFolder(commandLine);
        Path logFile = logFolder.orElseGet(() -> home.resolve(LOG_FOLDER)).resolve(logName + "_" + LocalDateTime.now().format(FILE_TIME) + "_"
                + traceId.substring(0, TRACE_ID_IN_FILE_NAME) + LOG_EXTENSION);
        try (ConfigurableApplicationContext context = start(home, logFile, logFolder.isPresent(), commandLine)) {
            return run(context, commandLine, traceId).code();
        } catch (Exception failure) {
            // Spring has logged the details, unless it failed before logging was set up.
            System.err.println("The report engine could not start; check its settings in " + home.resolve(CONFIG_FOLDER)
                    + " (trace ID " + traceId + "): " + rootMessage(failure));
            logStartFailure(logFile, commandLine, traceId, failure);
            return ExitCode.INVALID.code();
        } finally {
            RunLog.clear();
        }
    }

    /** Starts Spring with the environment's settings and the run's own log file, unless its log folder can't be used. */
    private static ConfigurableApplicationContext start(Path home, Path logFile, boolean ownLogFolder, CommandLine commandLine) {
        if (commandLine.home() != null && jobHome(commandLine).isEmpty()) {
            throw ReportException.invalid("REPORT_HOME is '" + commandLine.home() + "'; it must be the complete path of an"
                    + " existing folder, the one with " + CONFIG_FOLDER);
        }
        String logs = logSetting(commandLine);
        if (logs != null && !ownLogFolder) {
            throw ReportException.invalid("REPORT_LOGS is '" + logs + "'; it must be the complete path of a folder that the"
                    + " engine's account can write to");
        }
        SpringApplication application = new SpringApplication(ReportEngineApplication.class);
        // Arguments are report parameters only; they must never change the engine's settings.
        application.setAddCommandLineProperties(false);
        application.setRegisterShutdownHook(false);
        // For ${report.home} in the settings. Forward slashes: backslashes have a meaning in some JDBC addresses.
        String folder = home.toString().replace(File.separatorChar, '/');
        System.setProperty(HOME_PROPERTY, folder);
        String environment = environment(home, commandLine);
        System.setProperty(ENVIRONMENT_PROPERTY, environment);
        // A system property, so that SPRING_PROFILES_ACTIVE on the server can't add another environment.
        System.setProperty("spring.profiles.active", environment);
        application.setDefaultProperties(Map.of(
                // Only these: by default Spring also reads a config folder where the job happens to be started.
                "spring.config.location", "classpath:/,optional:file:" + folder + "/" + CONFIG_FOLDER + "/",
                "logging.file.name", logFile.toString()));
        return application.run();
    }

    /** Returns the home folder the job passes, or empty when it passes none or not the complete path of a folder. */
    private static Optional<Path> jobHome(CommandLine commandLine) {
        try {
            return Optional.ofNullable(commandLine.home()).map(Path::of)
                    .filter(folder -> folder.isAbsolute() && Files.isDirectory(folder)).map(Path::normalize);
        } catch (InvalidPathException invalid) {
            return Optional.empty();
        }
    }

    /** Returns the log folder the job or else the server asks for; {@code null} for none. */
    private static String logSetting(CommandLine commandLine) {
        String logs = commandLine.logs() != null ? commandLine.logs()
                : System.getProperty(LOGS_PROPERTY, System.getenv(LOGS_VARIABLE));
        return Text.isBlank(logs) ? null : logs.strip();
    }

    /** Returns the log folder that is asked for, created if needed; empty for none or one that can't be used. */
    private static Optional<Path> logFolder(CommandLine commandLine) {
        String logs = logSetting(commandLine);
        try {
            if (logs == null || !Path.of(logs).isAbsolute()) {
                return Optional.empty();
            }
            Path folder = Files.createDirectories(Path.of(logs).normalize());
            // Only writing shows that a share or a protected folder can be written to.
            Files.delete(Files.createTempFile(folder, "write-check", null));
            return Optional.of(folder);
        } catch (IOException | InvalidPathException | SecurityException unusable) {
            return Optional.empty();
        }
    }

    /**
     * Decides the run's environment. A server with its own {@code REPORT_ENV} belongs to that environment, whatever
     * the job says; only on a server without one does the job choose.
     */
    private static String environment(Path home, CommandLine commandLine) {
        String server = serverEnvironment();
        String job = lowerCase(commandLine.environment());
        if (!server.isEmpty() && !job.isEmpty() && !server.equals(job)) {
            throw ReportException.invalid("the job asks for environment " + job + ", but this server only runs " + server
                    + " (its environment variable REPORT_ENV)");
        }
        String name = server.isEmpty() ? job : server;
        if (name.isEmpty()) {
            throw ReportException.invalid("REPORT_ENV is not set; set it as an environment variable on this server, or pass"
                    + " --REPORT_ENV=uat if the server runs several environments");
        }
        if (!ENVIRONMENT_NAME.matcher(name).matches()) {
            throw ReportException.invalid("REPORT_ENV is '" + name + "'; it may only contain letters, digits, - and _");
        }
        Path file = home.resolve(CONFIG_FOLDER).resolve(SETTINGS_PREFIX + name + SETTINGS_EXTENSION);
        if (!Files.isRegularFile(file)) {
            throw ReportException.invalid("REPORT_ENV is " + name + ", but " + file + " does not exist");
        }
        return name;
    }

    /** Returns the server's own environment, or an empty string when it has none. */
    private static String serverEnvironment() {
        return lowerCase(System.getProperty(ENVIRONMENT_PROPERTY, System.getenv(ENVIRONMENT_VARIABLE)));
    }

    /** Returns a name trimmed and in lower case; {@code null} becomes empty. */
    private static String lowerCase(String name) {
        return name == null ? "" : name.strip().toLowerCase(Locale.ROOT);
    }

    /** Runs the report or the check in the started application, logs any failure, and returns the exit code. */
    private static ExitCode run(ConfigurableApplicationContext context, CommandLine commandLine, String traceId) {
        // Not @Slf4j: a static logger would start logback before main() sets the properties its log file needs.
        Logger log = LoggerFactory.getLogger(ReportEngineApplication.class);
        String task = commandLine.checkConfig() ? "Configuration check" : "Report " + commandLine.reportId();
        try {
            if (commandLine.checkConfig()) {
                context.getBean(ConfigurationCheck.class).run(commandLine);
            } else {
                context.getBean(ReportRunner.class).run(commandLine, traceId);
            }
            return ExitCode.SUCCESS;
        } catch (ReportException failure) {
            log.error("{} failed with exit code {} (trace ID {}). {}", task,
                    failure.exitCode().code(), traceId, failure.getMessage(), failure.getCause());
            return failure.exitCode();
        } catch (RuntimeException | Error unexpected) {
            log.error("{} failed unexpectedly with exit code {} (trace ID {}). {}", task,
                    ExitCode.REPORT_FAILURE.code(), traceId, unexpected.toString(), unexpected);
            return ExitCode.REPORT_FAILURE;
        }
    }

    /** Writes a failure to the run's log file when Spring stopped before its own logging started, so Elastic sees it. */
    private static void logStartFailure(Path logFile, CommandLine commandLine, String traceId, Exception failure) {
        if (Files.exists(logFile)) {
            return;
        }
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("@timestamp", Instant.now().toString());
        line.put("log", Map.of("level", "ERROR", "logger", ReportEngineApplication.class.getName()));
        String environment = serverEnvironment().isEmpty() ? lowerCase(commandLine.environment()) : serverEnvironment();
        line.put("service", environment.isEmpty() ? Map.of("name", NAME)
                : Map.of("name", NAME, "environment", environment));
        line.put("message", "The report engine could not start: " + rootMessage(failure));
        line.put("trace", Map.of("id", traceId));
        if (commandLine.reportId() != null) {
            line.put("report", Map.of("id", commandLine.reportId()));
        }
        if (commandLine.controlMOrderId() != null) {
            line.put("controlm", Map.of("order_id", commandLine.controlMOrderId()));
        }
        line.put("ecs", Map.of("version", ECS_VERSION));
        try {
            Files.createDirectories(logFile.getParent());
            Files.writeString(logFile, new JsonMapper().writeValueAsString(line) + "\n", StandardOpenOption.CREATE_NEW);
        } catch (IOException unwritable) {
            System.err.println("Could not write " + logFile + ": " + unwritable);
        }
    }

    /** Returns the message of a failure's deepest cause. */
    private static String rootMessage(Throwable failure) {
        Throwable root = failure;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root.getMessage() == null ? root.toString() : root.getMessage();
    }
}
