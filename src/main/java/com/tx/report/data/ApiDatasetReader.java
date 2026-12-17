package com.tx.report.data;

import com.tx.report.EngineSettings;
import com.tx.report.definition.ReportDefinition;
import com.tx.report.parameter.ParameterLog;
import com.tx.report.run.ExitCode;
import com.tx.report.run.ReportException;
import com.tx.report.run.RunLog;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * Calls a web API and reads its JSON answer as rows. The login is sent as HTTP Basic authentication and never logged.
 * A failure that may pass, such as a timeout, 429 or 5xx, is tried again and then ends the run with exit code 1; a
 * refused login ends it with exit code 3, and any other unusable answer with exit code 2.
 */
@Slf4j
@Component
public class ApiDatasetReader {
    private static final int TOO_MANY_REQUESTS = 429;
    private static final int SHOWN_ANSWER = 300;

    private final Map<String, EngineSettings.Api> apis;

    /** Creates the reader for the APIs in the settings. */
    ApiDatasetReader(EngineSettings settings) {
        this.apis = settings.apis();
    }

    /**
     * Returns an API's settings.
     *
     * @param name the API's logical name
     * @return the settings
     * @throws com.tx.report.run.ReportException with exit code 3 if this server has no such API
     */
    public EngineSettings.Api api(String name) {
        return EngineSettings.named(apis, name, "This server has no API " + name + " (report.apis)");
    }

    /**
     * Calls a dataset's API and reads the answer's rows.
     *
     * @param report  the report
     * @param dataset the dataset with the API and its path
     * @param values  typed parameter values by name
     * @param maxRows the most rows there may be
     * @param tooMany the message for more rows than that
     * @return the rows in the answer's order
     * @throws com.tx.report.run.ReportException if the call fails or the answer cannot be used
     */
    public List<Map<String, Object>> read(ReportDefinition report, ReportDefinition.Dataset dataset, Map<String, Object> values,
                                          int maxRows, String tooMany) {
        long started = System.nanoTime();
        ReportDefinition.ApiCall call = dataset.api();
        EngineSettings.Api api = api(call.api());
        String what = "dataset " + dataset.name();
        ApiPath.Filled path;
        try {
            path = new ApiPath(call.path()).fill(values,
                    name -> report.parameter(name).map(ReportDefinition.Parameter::sensitive).orElse(false));
        } catch (IllegalArgumentException missing) {
            throw ReportException.invalid(StringUtils.capitalize(what) + ": " + missing.getMessage());
        }
        log.info("{}: calling API {} GET {}{} (as {}), at most {} s{}  With {}", StringUtils.capitalize(what), call.api(),
                api.base(), path.logged(), api.hasLogin() ? api.username() : "no login", api.readTimeout().toSeconds(),
                System.lineSeparator(), ParameterLog.values(report, new ApiPath(call.path()).names(), values));
        Answer answer = call(api, call.api(), URI.create(api.base() + path.path()), what);
        List<Map<String, Object>> rows;
        try {
            rows = JsonRows.read(answer.body(), call.rows(), call.dates());
        } catch (IllegalArgumentException unusable) {
            throw failure("The answer of API " + call.api() + " for " + what + " can't be used: " + unusable.getMessage());
        }
        if (rows.size() > maxRows) {
            throw failure(tooMany);
        }
        log.info("{}: {} rows in {} s ({} B, {}). Fields: {}", StringUtils.capitalize(what), rows.size(),
                RunLog.seconds(started), answer.body().length, answer.tries() == 1 ? "1 try" : answer.tries() + " tries",
                rows.isEmpty() ? "none" : String.join(", ", rows.get(0).keySet()));
        return rows;
    }

    /**
     * An API's answer.
     *
     * @param body  the answer's bytes
     * @param tries how many calls it took
     */
    private record Answer(byte[] body, int tries) {
    }

    /** Calls the API, trying again after a failure that may pass. */
    private Answer call(EngineSettings.Api api, String name, URI address, String what) {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(api.connectTimeout())
                // A redirect could take the login to another address.
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        HttpRequest.Builder request = HttpRequest.newBuilder(address).GET().timeout(api.readTimeout())
                .header("Accept", "application/json");
        if (api.hasLogin()) {
            String login = api.username() + ":" + api.password();
            request.header("Authorization", "Basic " + Base64.getEncoder().encodeToString(login.getBytes(StandardCharsets.UTF_8)));
        }
        HttpRequest built = request.build();
        Duration wait = api.retryWait();
        for (int tries = 1; ; tries++) {
            String temporary;
            try {
                HttpResponse<InputStream> response = client.send(built, HttpResponse.BodyHandlers.ofInputStream());
                int status = response.statusCode();
                byte[] body = read(response.body(), api.maxResponseSize().toBytes(), name, what);
                if (status >= 200 && status < 300) {
                    return new Answer(body, tries);
                }
                if (status == 401 || status == 403) {
                    throw ReportException.invalid("API " + name + " refused the login for " + what + " (HTTP " + status
                            + "); check report.apis." + name + ".username and password, and the login's rights");
                }
                if (status != TOO_MANY_REQUESTS && status < 500) {
                    throw failure("API " + name + " answered HTTP " + status + " for " + what + (status >= 300 && status < 400
                            ? ", a redirect to " + response.headers().firstValue("Location").orElse("?")
                            + "; put the address it names in report.apis." + name + ".url" : "") + shown(body));
                }
                temporary = "HTTP " + status + shown(body);
            } catch (HttpTimeoutException timeout) {
                temporary = "no answer within " + (timeout instanceof HttpConnectTimeoutException
                        ? api.connectTimeout().toSeconds() + " s to connect" : api.readTimeout().toSeconds() + " s");
            } catch (IOException noConnection) {
                temporary = "no connection: " + noConnection;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new ReportException(ExitCode.TEMPORARY_FAILURE, "The call to API " + name + " was interrupted", interrupted);
            }
            if (tries > api.retries()) {
                throw new ReportException(ExitCode.TEMPORARY_FAILURE, "API " + name + " failed for " + what + " after " + tries
                        + (tries == 1 ? " try: " : " tries: ") + temporary, null);
            }
            log.warn("API {} failed for {} ({}); trying again in {} s", name, what, temporary, wait.toMillis() / 1000.0);
            sleep(wait);
            wait = wait.multipliedBy(2);
        }
    }

    /** Reads the whole answer, failing when it is larger than allowed. */
    private static byte[] read(InputStream body, long max, String name, String what) throws IOException {
        try (InputStream in = body) {
            byte[] bytes = in.readNBytes((int) Math.min(max + 1, Integer.MAX_VALUE - 8));
            if (bytes.length > max) {
                throw failure("The answer of API " + name + " for " + what + " is larger than " + max
                        + " bytes (report.apis." + name + ".max-response-size)");
            }
            return bytes;
        }
    }

    /** Returns the start of an answer, for a message. */
    private static String shown(byte[] body) {
        String text = new String(body, 0, Math.min(body.length, SHOWN_ANSWER), StandardCharsets.UTF_8).strip();
        return text.isEmpty() ? "" : ": " + text.replaceAll("\\s+", " ") + (body.length > SHOWN_ANSWER ? " ..." : "");
    }

    /** Waits before trying again; an interrupt ends the run with exit code 1. */
    private static void sleep(Duration wait) {
        try {
            Thread.sleep(wait.toMillis());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new ReportException(ExitCode.TEMPORARY_FAILURE, "The run was interrupted", interrupted);
        }
    }

    /** Returns a failure with exit code 2. */
    private static ReportException failure(String message) {
        return new ReportException(ExitCode.REPORT_FAILURE, message, null);
    }
}
