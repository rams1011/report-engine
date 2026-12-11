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
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Entry point: one process produces one report and returns an {@link ExitCode}. */
@SpringBootApplication
@ConfigurationPropertiesScan
public class ReportEngineApplication {

    private static final String ENVIRONMENT = "report.env";
    private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    public static void main(String[] args) {
        System.exit(execute(args));
    }

    /** Runs the report and returns the exit code; never throws. */
    static int execute(String... args) {
        CommandLine commandLine = CommandLine.parse(args);
        // First of all, so that errors while Spring starts carry the IDs too.
        String traceId = RunLog.start(commandLine.reportId(), commandLine.controlMOrderId());
        Path home = Path.of(System.getProperty("report.home", ".")).toAbsolutePath().normalize();
        // One file per run: several processes cannot safely write to the same one.
        Path logFile = home.resolve("logs").resolve((commandLine.checkConfig() ? "check-config" : commandLine.reportId() == null ? "unknown" : commandLine.reportId())
                + "_" + LocalDateTime.now().format(FILE_TIME) + "_" + traceId.substring(0, 8) + ".json");
        try (ConfigurableApplicationContext context = start(home, logFile, commandLine)) {
            return run(context, commandLine, traceId).code();
        } catch (Exception failure) {
            // Spring has logged the details, unless it failed before logging was set up.
            System.err.println("The report engine could not start; check its settings in " + home.resolve("config")
                    + " (trace ID " + traceId + "): " + rootMessage(failure));
            logStartFailure(logFile, commandLine, traceId, failure);
            return ExitCode.INVALID.code();
        } finally {
            RunLog.clear();
        }
    }

    private static ConfigurableApplicationContext start(Path home, Path logFile, CommandLine commandLine) {
        SpringApplication application = new SpringApplication(ReportEngineApplication.class);
        // Arguments are report parameters only; they must never change the engine's settings.
        application.setAddCommandLineProperties(false);
        application.setRegisterShutdownHook(false);
        // For ${report.home} in the settings. Forward slashes: backslashes have a meaning in some JDBC addresses.
        String folder = home.toString().replace(File.separatorChar, '/');
        System.setProperty("report.home", folder);
        String environment = environment(home, commandLine);
        System.setProperty(ENVIRONMENT, environment);
        // A system property, so that SPRING_PROFILES_ACTIVE on the server can't add another environment.
        System.setProperty("spring.profiles.active", environment);
        application.setDefaultProperties(Map.of(
                // Only these: by default Spring also reads a config folder where the job happens to be started.
                "spring.config.location", "classpath:/,optional:file:" + folder + "/config/",
                "logging.file.name", logFile.toString()));
        return application.run();
    }

    /**
     * The environment of this run. A server with its own {@code REPORT_ENV} belongs to that environment, whatever a
     * job says. Only on a server without one, which runs several environments, does the job choose.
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
        if (!name.matches("[a-z0-9][a-z0-9_-]*")) {
            throw ReportException.invalid("REPORT_ENV is '" + name + "'; it may only contain letters, digits, - and _");
        }
        Path file = home.resolve("config").resolve("application-" + name + ".yaml");
        if (!Files.isRegularFile(file)) {
            throw ReportException.invalid("REPORT_ENV is " + name + ", but " + file + " does not exist");
        }
        return name;
    }

    private static String serverEnvironment() {
        return lowerCase(System.getProperty(ENVIRONMENT, System.getenv("REPORT_ENV")));
    }

    private static String lowerCase(String name) {
        return name == null ? "" : name.strip().toLowerCase(Locale.ROOT);
    }

    private static ExitCode run(ConfigurableApplicationContext context, CommandLine commandLine, String traceId) {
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

    /** Settings that cannot even be read stop Spring before its log file exists; Elastic should still see that. */
    private static void logStartFailure(Path logFile, CommandLine commandLine, String traceId, Exception failure) {
        if (Files.exists(logFile)) {
            return;
        }
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("@timestamp", Instant.now().toString());
        line.put("log", Map.of("level", "ERROR", "logger", ReportEngineApplication.class.getName()));
        String environment = serverEnvironment().isEmpty() ? lowerCase(commandLine.environment()) : serverEnvironment();
        line.put("service", environment.isEmpty() ? Map.of("name", "report-engine")
                : Map.of("name", "report-engine", "environment", environment));
        line.put("message", "The report engine could not start: " + rootMessage(failure));
        line.put("trace", Map.of("id", traceId));
        if (commandLine.reportId() != null) {
            line.put("report", Map.of("id", commandLine.reportId()));
        }
        if (commandLine.controlMOrderId() != null) {
            line.put("controlm", Map.of("order_id", commandLine.controlMOrderId()));
        }
        line.put("ecs", Map.of("version", "8.11"));
        try {
            Files.createDirectories(logFile.getParent());
            Files.writeString(logFile, new JsonMapper().writeValueAsString(line) + "\n", StandardOpenOption.CREATE_NEW);
        } catch (IOException unwritable) {
            System.err.println("Could not write " + logFile + ": " + unwritable);
        }
    }

    private static String rootMessage(Throwable failure) {
        Throwable root = failure;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root.getMessage() == null ? root.toString() : root.getMessage();
    }
}
