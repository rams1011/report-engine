package com.tx.report;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.system.CapturedOutput;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static com.tx.report.run.ExitCode.INVALID;
import static com.tx.report.run.ExitCode.REPORT_FAILURE;
import static com.tx.report.run.ExitCode.SUCCESS;
import static com.tx.report.run.ExitCode.TEMPORARY_FAILURE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** Tests the All7 YTD report as a CSV file whose rows come from a web API on a local test server. */
class ApiReportTest extends EngineFixture {

    private static final String USER = "reports";
    private static final String PASSWORD = "Api-Secret-0815";
    private static final String PASSWORD_VARIABLE = "POLICY_API_PASSWORD";
    private static final String CSV_FILE = "quicksolver_all7_ytd_202610.csv";
    private static final String TEMPLATE_FILE = TEMPLATES + CSV_TEMPLATE;
    private static final String SQL_DATASETS = """
              dwp:    { query: ../sql/all7-dwp.sql }
              totals: { query: ../sql/all7-dwp-totals.sql, shape: row }
            """;
    private static final String API_DATASET = "  dwp:    { api: POLICY_API, path: \"/v1/all7/dwp?from={YTD_START}&to={YTD_END}\","
            + " rows: data.items, dates: [PREMIUM_MONTH] }\n";
    private static final String API_TOTALS = "  totals: { api: POLICY_API, path: \"/v1/all7/totals?from={YTD_START}&to={YTD_END}\","
            + " shape: row }\n";
    /** The address of the totals, which always give {@link #TOTALS}. */
    private static final String TOTALS_PATH = "/v1/all7/totals";

    /** The CSV report of the fixture, without a database, with its rows from the API. */
    private static final String API_DEFINITION = CsvReportTest.CSV_DEFINITION
            .replace("database:\n  datasource: POLICY_DB\n", "")
            .replace(SQL_DATASETS, API_DATASET + API_TOTALS);

    private static final String DWP = """
            {"data": {"items": [
              {"COMPANY_CD": "01", "WRITTEN_PREMIUM": 150000.50, "DIA_RATE": "2.36"},
              {"COMPANY_CD": "02", "WRITTEN_PREMIUM": 80000, "DIA_RATE": "2.38"}
            ]}}""";
    private static final String TOTALS = "{\"COMPANIES\": 2, \"WRITTEN_PREMIUM\": 230000.50}";

    /** The demo's file, with RUN_TIMESTAMP in place of the time of the run. */
    private static final String ALL7_CSV = """
            H,QUICKSOLVER_ALL7,20260101,20261031,RUN_TIMESTAMP\r
            Record,Company,Written premium,DIA rate\r
            D,01,150000.50,2.36\r
            D,02,80000.00,2.38\r
            T,2,230000.50,\r
            """;

    private HttpServer server;
    /** The answers the server gives for the premiums, in turn; the last one again and again. */
    private final Deque<Answer> answers = new ArrayDeque<>();
    private boolean ownAnswers;
    private final List<String> calls = new CopyOnWriteArrayList<>();
    private final List<String> logins = new CopyOnWriteArrayList<>();

    /**
     * One answer of the test server.
     *
     * @param status the HTTP status
     * @param body   the JSON body
     */
    private record Answer(int status, String body) {
    }

    @BeforeEach
    void startApi() throws IOException {
        assertFalse(API_DEFINITION.contains("query: ../sql/") || API_DEFINITION.contains("datasource: POLICY_DB"),
                "the fixture's definition has changed");
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            calls.add(exchange.getRequestURI().toString());
            logins.add(String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
            Answer answer;
            if (exchange.getRequestURI().getPath().startsWith(TOTALS_PATH)) {
                answer = new Answer(200, TOTALS);
            } else {
                synchronized (answers) {
                    answer = answers.size() > 1 ? answers.poll() : answers.peek();
                }
            }
            byte[] body = answer.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(answer.status(), body.length == 0 ? -1 : body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        appendSettings("""
                  apis:
                    POLICY_API:
                      url: "http://localhost:%d/"
                      username: %s
                      password: ${%s}
                      retry-wait: 0s
                """.formatted(server.getAddress().getPort(), USER, PASSWORD_VARIABLE));
        System.setProperty(PASSWORD_VARIABLE, PASSWORD);
        writeReport(ALL7_YTD, API_DEFINITION);
        answers.add(new Answer(200, DWP));
    }

    @AfterEach
    void stopApi() {
        server.stop(0);
        System.clearProperty(PASSWORD_VARIABLE);
    }

    @Test
    void theRowsComeFromTheApi(CapturedOutput console) throws Exception {
        assertExit(SUCCESS, runAll7(), console.getAll());
        assertEquals(ALL7_CSV, output());
        assertEquals(List.of("/v1/all7/dwp?from=2026-01-01&to=2026-10-31", "/v1/all7/totals?from=2026-01-01&to=2026-10-31"),
                calls);
        String login = "Basic " + Base64.getEncoder().encodeToString((USER + ":" + PASSWORD).getBytes(StandardCharsets.UTF_8));
        assertEquals(List.of(login, login), logins);
        assertOut(console, "Dataset dwp: calling API POLICY_API GET http://localhost:" + server.getAddress().getPort()
                + "/v1/all7/dwp?from=2026-01-01&to=2026-10-31 (as reports)", "Dataset dwp: 2 rows in",
                "Fields: COMPANY_CD, WRITTEN_PREMIUM, DIA_RATE", "Dataset totals: 1 rows in");
        assertPasswordIsNotShown(console);
        assertExit(SUCCESS, checkConfig(), console.getAll());
        assertEquals(2, calls.size(), "the check does not call the API");
    }

    @Test
    void oneObjectIsOneRow() throws Exception {
        writeReport(ALL7_YTD, API_DEFINITION.replace(API_DATASET, "  dwp:    { api: POLICY_API, path: /v1/all7/dwp }\n"));
        write(TEMPLATE_FILE, "{{#each dwp}}\nD,{{COMPANY_CD}},{{WRITTEN_PREMIUM}},{{DIA_RATE}}\n{{/each}}\n"
                + "T,{{totals.COMPANIES}},{{totals.WRITTEN_PREMIUM}}\n");
        answer(200, "{\"COMPANY_CD\": \"01\", \"WRITTEN_PREMIUM\": 0.1, \"DIA_RATE\": null}");
        assertExit(SUCCESS, runAll7());
        assertEquals("D,01,0.1,\r\nT,2,230000.50\r\n", output());
    }

    @Test
    void nestedObjectsAndListsStayNested() throws Exception {
        write(TEMPLATE_FILE, """
                {{#each dwp}}
                D,{{COMPANY_CD}},{{premium.WRITTEN_PREMIUM}}
                {{#each surcharges}}
                S,{{SURCHARGE_AMT}},{{SURCHARGE_TEXT}}
                {{/each}}
                {{/each}}
                """);
        answer(200, """
                {"data": {"items": [
                  {"COMPANY_CD": "01", "premium": {"WRITTEN_PREMIUM": 150000.50},
                   "surcharges": [{"SURCHARGE_AMT": 1011, "SURCHARGE_TEXT": "Late filing surcharge"},
                                  {"SURCHARGE_AMT": 9, "SURCHARGE_TEXT": "Audit, late"}]},
                  {"COMPANY_CD": 12345678901234567, "premium": null, "surcharges": []}
                ]}}""");
        assertExit(SUCCESS, runAll7());
        assertEquals("D,01,150000.50\r\nS,1011,Late filing surcharge\r\nS,9,\"Audit, late\"\r\nD,12345678901234567,\r\n",
                output());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"'{\"data\": {\"items\": []}}'", "'{\"data\": {\"items\": null}}'"})
    void noRowsIsNoData(String body) throws Exception {
        writeReport(ALL7_YTD, API_DEFINITION.replace("type: CSV", "type: CSV\n  whenEmpty: SKIP"));
        answer(200, body);
        assertExit(SUCCESS, runAll7());
        assertNoReport();
    }

    @Test
    void nullAndLeftOutFieldsAreBlank() throws Exception {
        // A null value, or a field that other rows have (APIs often leave out a null field), is blank.
        write(TEMPLATE_FILE, """
                {{#each dwp}}
                {{COMPANY_CD}},{{WRITTEN_PREMIUM:0.00}},{{PREMIUM_MONTH:yyyyMMdd}},{{surcharge.SURCHARGE_TEXT}}
                {{#if WRITTEN_PREMIUM}}
                has a premium
                {{/if}}
                {{/each}}
                """);
        answer(200, """
                {"data": {"items": [
                  {"COMPANY_CD": "01", "WRITTEN_PREMIUM": null, "PREMIUM_MONTH": null, "surcharge": {"SURCHARGE_TEXT": null}},
                  {"COMPANY_CD": "02", "WRITTEN_PREMIUM": 1, "PREMIUM_MONTH": "2026-01-01", "surcharge": null},
                  {"COMPANY_CD": "03", "surcharge": {}},
                  {"COMPANY_CD": "04", "WRITTEN_PREMIUM": 2.5, "PREMIUM_MONTH": "2026-10-01T09:30:00",
                   "surcharge": {"SURCHARGE_TEXT": "Late filing surcharge"}}
                ]}}""");
        assertExit(SUCCESS, runAll7());
        assertEquals("01,,,\r\n02,1.00,20260101,\r\nhas a premium\r\n03,,,\r\n04,2.50,20261001,Late filing surcharge\r\n"
                + "has a premium\r\n", output());
    }

    @Test
    void aFieldNoRowHasFailsTheReport(CapturedOutput console) throws Exception {
        write(TEMPLATE_FILE, "{{#each dwp}}\n{{COMPANY_CD}},{{WRITTEN_PREMIUM}}\n{{/each}}\n");
        answer(200, "{\"data\": {\"items\": [{\"COMPANY_CD\": \"01\"}, {\"COMPANY_CD\": \"02\"}]}}");
        assertExit(REPORT_FAILURE, runAll7(), console.getAll());
        assertConsole(console, "Template uses data that is missing: {{WRITTEN_PREMIUM}}");
        assertNoReport();
    }

    @Test
    void aTemporaryFailureIsTriedAgain(CapturedOutput console) throws Exception {
        answer(503, "busy");
        answer(200, DWP);
        assertExit(SUCCESS, runAll7(), console.getAll());
        assertEquals(3, calls.size(), "the premiums twice, then the totals");
        assertOut(console, "API POLICY_API failed for dataset dwp (HTTP 503: busy); trying again");
    }

    @Test
    void aFailureThatLastsEndsTheRunForARerun(CapturedOutput console) throws Exception {
        answer(500, "{\"error\": \"down\"}");
        assertExit(TEMPORARY_FAILURE, runAll7(), console.getAll());
        assertEquals(3, calls.size(), "the first try and two more");
        assertConsole(console, "API POLICY_API failed for dataset dwp after 3 tries: HTTP 500: {\"error\": \"down\"}");
        assertNoReport();
    }

    @Test
    void noServerIsATemporaryFailure(CapturedOutput console) throws Exception {
        server.stop(0);
        assertExit(TEMPORARY_FAILURE, runAll7(), console.getAll());
        assertConsole(console, "after 3 tries: no connection");
    }

    @Test
    void aRefusedLoginIsInvalidAndNotTriedAgain(CapturedOutput console) throws Exception {
        answer(401, "");
        assertExit(INVALID, runAll7(), console.getAll());
        assertEquals(1, calls.size());
        assertConsole(console, "API POLICY_API refused the login for dataset dwp (HTTP 401); check report.apis.POLICY_API.username"
                + " and password");
        assertPasswordIsNotShown(console);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "404 | '{\"error\": \"no such year\"}'                 | API POLICY_API answered HTTP 404 for dataset dwp: {\"error\": \"no such year\"}",
            "200 | '<html>oops</html>'                             | The answer of API POLICY_API for dataset dwp can't be used: the answer is not JSON",
            "200 | '{\"items\": []}'                               | can't be used: the answer has no data (rows: data.items)",
            "200 | '{\"data\": {\"items\": [1, 2]}}'              | can't be used: item 1 of data.items is number, not an object",
            "200 | '{\"data\": {\"items\": \"none\"}}'             | can't be used: data.items is text, not a list of objects or one object",
            "200 | '{\"data\": {\"items\": [{\"PREMIUM_MONTH\": \"31/12\"}]}}' | can't be used: row 1: PREMIUM_MONTH is '31/12', not a date"})
    void anAnswerThatCantBeUsedFailsTheReport(int status, String body, String message, CapturedOutput console) throws Exception {
        answer(status, body);
        assertExit(REPORT_FAILURE, runAll7(), console.getAll());
        assertConsole(console, message);
        assertNoReport();
    }

    @Test
    void severalObjectsForOneRowFailTheReport(CapturedOutput console) throws Exception {
        writeReport(ALL7_YTD, API_DEFINITION.replace(API_DATASET, "  dwp:    { api: POLICY_API, path: /v1/all7/dwp, rows: data.items,"
                + " shape: row }\n"));
        write(TEMPLATE_FILE, "{{dwp.COMPANY_CD}}\n");
        assertExit(REPORT_FAILURE, runAll7(), console.getAll());
        assertConsole(console, "Dataset dwp must give one row (shape: row), but gave several");
    }

    @Test
    void aTooLargeAnswerFailsTheReport(CapturedOutput console) throws Exception {
        appendSettings("      max-response-size: 10B\n");
        assertExit(REPORT_FAILURE, runAll7(), console.getAll());
        assertConsole(console, "The answer of API POLICY_API for dataset dwp is larger than 10 bytes");
    }

    @Test
    void aReportMayMixQueriesAndApis() throws Exception {
        writeReport(ALL7_YTD, CsvReportTest.CSV_DEFINITION.replace("  totals: { query: ../sql/all7-dwp-totals.sql, shape: row }\n",
                "  totals: { api: POLICY_API, path: \"/v1/all7/totals/{REPORT_YEAR}\", shape: row }\n"));
        assertExit(SUCCESS, runAll7());
        assertEquals(ALL7_CSV, output());
        assertEquals(List.of("/v1/all7/totals/2026"), calls);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "'api: POLICY_API, path'  | 'query: ../sql/all7-dwp.sql, api: POLICY_API, path' | 'dataset dwp: use either query, sql or api, not several of them'",
            "'api: POLICY_API, path'  | 'api: POLICY_API, datasource: POLICY_DB, path'     | dataset dwp: datasource is only for a query",
            "'api: POLICY_API, '      | ''                                                 | dataset dwp: api is missing",
            "'path: \"/v1/all7/dwp'   | 'path: \"v1/all7/dwp'                              | dataset dwp: path: 'v1/all7/dwp?from={YTD_START}&to={YTD_END}' must start with one /",
            "'{YTD_END}'              | '{YTD_FINISH}'                                     | dataset dwp: path: {YTD_FINISH} is not a parameter",
            "'{YTD_START}'            | '{YTD_START:HH}'                                   | dataset dwp: path: 'HH' is not a format for YTD_START (LocalDate)",
            "'rows: data.items'       | 'rows: data items'                                 | dataset dwp: rows 'data items' must be field names joined by dots",
            "'api: POLICY_API'        | 'api: OTHER_API'                                   | This server has no API OTHER_API (report.apis); its settings contain [POLICY_API]"})
    void mistakesInTheDefinition(String correct, String mistake, String problem, CapturedOutput console) throws Exception {
        String definition = API_DEFINITION.replace(correct, mistake);
        assertFalse(definition.equals(API_DEFINITION), "the mistake is not in the definition");
        writeReport(ALL7_YTD, definition);
        assertExit(INVALID, runAll7(), console.getAll());
        assertConsole(console, problem);
        assertEquals(List.of(), calls);
        assertExit(INVALID, checkConfig());
    }

    @Test
    void aReportWithAQueryStillNeedsItsDatasource(CapturedOutput console) throws Exception {
        writeReport(ALL7_YTD, CsvReportTest.CSV_DEFINITION.replace("database:\n  datasource: POLICY_DB\n", ""));
        assertExit(INVALID, runAll7(), console.getAll());
        assertConsole(console, "database.datasource is missing");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "'url: \"http://localhost'  | 'url: \"http://api.example.com' | report.apis.POLICY_API.url must start with https://; only localhost may use http",
            "'url: \"http://'           | 'url: \"http://me:pw@'          | report.apis.POLICY_API.url must hold no login, ? or #",
            "'username: reports'        | 'username: \"\"'                | report.apis.POLICY_API: set both username and password, or neither"})
    void mistakesInTheSettings(String correct, String mistake, String problem, CapturedOutput console) throws Exception {
        String settings = Files.readString(home.resolve("config/application.yaml"));
        write("config/application.yaml", settings.replace(correct, mistake));
        assertExit(INVALID, runAll7(), console.getAll());
        assertConsole(console, problem);
    }

    @Test
    void aMissingPasswordVariableStopsTheEngine(CapturedOutput console) {
        System.clearProperty(PASSWORD_VARIABLE);
        assertExit(INVALID, runAll7(), console.getAll());
        assertConsole(console, "report.apis.POLICY_API.password uses the variable " + PASSWORD_VARIABLE + ", which is not set");
    }

    /** Makes the server give this answer, in turn, in place of the fixture's answers. */
    private void answer(int status, String body) {
        synchronized (answers) {
            if (!ownAnswers) {
                answers.clear();
                ownAnswers = true;
            }
            answers.add(new Answer(status, body));
        }
    }

    /** Returns the written file, with RUN_TIMESTAMP in place of the time in the header line. */
    private String output() throws IOException {
        return Files.readString(home.resolve(OUTPUT).resolve(CSV_FILE)).replaceFirst("^(H,[^\r\n]*),\\d{14}(?=\r?\n)",
                "$1,RUN_TIMESTAMP");
    }

    /** Asserts that neither the password nor the login header is on the console or in the log. */
    private void assertPasswordIsNotShown(CapturedOutput console) throws IOException {
        assertFalse(console.getAll().contains(PASSWORD), "the password must not be printed");
        assertFalse(log().toString().contains(PASSWORD), "the password must not be logged");
        String basic = Base64.getEncoder().encodeToString((USER + ":" + PASSWORD).getBytes(StandardCharsets.UTF_8));
        assertFalse(console.getAll().contains(basic) || log().toString().contains(basic), "the login header must not be shown");
    }
}
