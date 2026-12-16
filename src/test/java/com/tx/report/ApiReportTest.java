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

/** The fixture's report with its rows from a web API, called on a server of the test's own. */
class ApiReportTest extends EngineFixture {

    private static final String USER = "reports";
    private static final String PASSWORD = "Api-Secret-0815";
    private static final String PASSWORD_VARIABLE = "SALES_API_PASSWORD";
    private static final String CSV_FILE = "sales_2025Q4.csv";
    private static final String TEMPLATE_FILE = "definitions/templates/sales.csv.tmpl";
    private static final String SQL_DATASET = "  sales: { query: ../sql/sales.sql }\n";
    private static final String API_DATASET = "  sales: { api: SALES_API, path: \"/v1/sales?region={REGION}&from={PERIOD_START}"
            + "&to={PERIOD_END}\", rows: data.items, dates: [SOLD_ON] }\n";

    /** The CSV report of the fixture, without a database, with its rows from the API. */
    private static final String API_DEFINITION = CsvReportTest.CSV_DEFINITION
            .replace("database:\n  datasource: SALES_DB\n", "")
            .replace(SQL_DATASET, API_DATASET);

    private static final String TEMPLATE = """
            Region,{{REGION}}
            {{#each sales}}
            {{ITEM}},{{AMOUNT:0.00}},{{SOLD_ON:yyyyMMdd}}
            {{/each}}
            """;

    private static final String SALES = """
            {"data": {"items": [
              {"ITEM": "Laptop", "AMOUNT": 700.00, "SOLD_ON": "2025-12-31"},
              {"ITEM": "Mouse, wireless", "AMOUNT": 20.5, "SOLD_ON": "2025-10-01T09:30:00"}
            ]}}""";

    private HttpServer server;
    /** The answers the server gives, in turn; the last one again and again. */
    private final Deque<Answer> answers = new ArrayDeque<>();
    private boolean ownAnswers;
    private final List<String> calls = new CopyOnWriteArrayList<>();
    private final List<String> logins = new CopyOnWriteArrayList<>();

    private record Answer(int status, String body) {
    }

    @BeforeEach
    void startApi() throws IOException {
        assertFalse(API_DEFINITION.contains("query: ../sql/sales.sql") || API_DEFINITION.contains("datasource: SALES_DB"),
                "the fixture's definition has changed");
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            calls.add(exchange.getRequestURI().toString());
            logins.add(String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
            Answer answer;
            synchronized (answers) {
                answer = answers.size() > 1 ? answers.poll() : answers.peek();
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
                    SALES_API:
                      url: "http://localhost:%d/"
                      username: %s
                      password: ${%s}
                      retry-wait: 0s
                """.formatted(server.getAddress().getPort(), USER, PASSWORD_VARIABLE));
        System.setProperty(PASSWORD_VARIABLE, PASSWORD);
        writeReport(SALES_QTR, API_DEFINITION);
        write(TEMPLATE_FILE, TEMPLATE);
        answers.add(new Answer(200, SALES));
    }

    @AfterEach
    void stopApi() {
        server.stop(0);
        System.clearProperty(PASSWORD_VARIABLE);
    }

    @Test
    void theRowsComeFromTheApi(CapturedOutput console) throws Exception {
        assertExit(SUCCESS, runSales(), console.getAll());
        assertEquals("Region,007\r\nLaptop,700.00,20251231\r\n\"Mouse, wireless\",20.50,20251001\r\n", output());
        assertEquals(List.of("/v1/sales?region=007&from=2025-10-01&to=2025-12-31"), calls);
        assertEquals(List.of("Basic " + Base64.getEncoder().encodeToString((USER + ":" + PASSWORD).getBytes(StandardCharsets.UTF_8))),
                logins);
        assertOut(console, "Dataset sales: calling API SALES_API GET http://localhost:" + server.getAddress().getPort()
                + "/v1/sales?region=007&from=2025-10-01&to=2025-12-31 (as reports)", "Dataset sales: 2 rows in",
                "Fields: ITEM, AMOUNT, SOLD_ON");
        assertPasswordIsNotShown(console);
        assertExit(SUCCESS, checkConfig(), console.getAll());
        assertEquals(1, calls.size(), "the check does not call the API");
    }

    @Test
    void oneObjectIsOneRow() throws Exception {
        writeReport(SALES_QTR, API_DEFINITION.replace(API_DATASET,
                "  sales: { api: SALES_API, path: /v1/total }\n  total: { api: SALES_API, path: /v1/total, shape: row }\n"));
        write(TEMPLATE_FILE, "{{#each sales}}\n{{ITEM}}\n{{/each}}\nTotal,{{total.AMOUNT}},{{total.PAID}},{{total.NOTE}}\n");
        answer(200, "{\"ITEM\": \"All\", \"AMOUNT\": 0.1, \"PAID\": true, \"NOTE\": null}");
        assertExit(SUCCESS, runSales());
        assertEquals("All\r\nTotal,0.1,true,\r\n", output());
    }

    @Test
    void nestedObjectsAndListsStayNested() throws Exception {
        write(TEMPLATE_FILE, """
                {{#each sales}}
                O,{{ID}},{{customer.name}}
                {{#each lines}}
                L,{{SKU}},{{QTY}}
                {{/each}}
                {{/each}}
                """);
        writeReport(SALES_QTR, API_DEFINITION.replace(", dates: [SOLD_ON]", ""));
        answer(200, """
                {"data": {"items": [
                  {"ID": 12345678901234567, "customer": {"name": "Acme"}, "lines": [{"SKU": "a", "QTY": 2}, {"SKU": "b", "QTY": 1}]},
                  {"ID": 2, "customer": null, "lines": []}
                ]}}""");
        assertExit(SUCCESS, runSales());
        assertEquals("O,12345678901234567,Acme\r\nL,a,2\r\nL,b,1\r\nO,2,\r\n", output());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"'{\"data\": {\"items\": []}}'", "'{\"data\": {\"items\": null}}'"})
    void noRowsIsNoData(String body) throws Exception {
        writeReport(SALES_QTR, API_DEFINITION.replace("type: CSV", "type: CSV\n  whenEmpty: SKIP"));
        answer(200, body);
        assertExit(SUCCESS, runSales());
        assertNoReport();
    }

    /** A null value, or a field that other rows have (APIs often leave out a null field), is blank. */
    @Test
    void nullAndLeftOutFieldsAreBlank() throws Exception {
        write(TEMPLATE_FILE, """
                {{#each sales}}
                {{ITEM}},{{AMOUNT:0.00}},{{SOLD_ON:yyyyMMdd}},{{customer.name}}
                {{#if AMOUNT}}
                has an amount
                {{/if}}
                {{/each}}
                """);
        answer(200, """
                {"data": {"items": [
                  {"ITEM": "A", "AMOUNT": null, "SOLD_ON": null, "customer": {"name": null}},
                  {"ITEM": "B", "AMOUNT": 1, "SOLD_ON": "2025-10-01", "customer": null},
                  {"ITEM": "C", "customer": {}},
                  {"ITEM": "D", "AMOUNT": 2.5, "SOLD_ON": "2025-12-31", "customer": {"name": "Acme"}}
                ]}}""");
        assertExit(SUCCESS, runSales());
        assertEquals("A,,,\r\nB,1.00,20251001,\r\nhas an amount\r\nC,,,\r\nD,2.50,20251231,Acme\r\nhas an amount\r\n", output());
    }

    @Test
    void aFieldNoRowHasFailsTheReport(CapturedOutput console) throws Exception {
        write(TEMPLATE_FILE, "{{#each sales}}\n{{ITEM}},{{AMOUNT}}\n{{/each}}\n");
        answer(200, "{\"data\": {\"items\": [{\"ITEM\": \"A\"}, {\"ITEM\": \"B\"}]}}");
        assertExit(REPORT_FAILURE, runSales(), console.getAll());
        assertConsole(console, "Template uses data that is missing: {{AMOUNT}}");
        assertNoReport();
    }

    @Test
    void aTemporaryFailureIsTriedAgain(CapturedOutput console) throws Exception {
        answer(503, "busy");
        answer(200, SALES);
        assertExit(SUCCESS, runSales(), console.getAll());
        assertEquals(2, calls.size());
        assertOut(console, "API SALES_API failed for dataset sales (HTTP 503: busy); trying again");
    }

    @Test
    void aFailureThatLastsEndsTheRunForARerun(CapturedOutput console) throws Exception {
        answer(500, "{\"error\": \"down\"}");
        assertExit(TEMPORARY_FAILURE, runSales(), console.getAll());
        assertEquals(3, calls.size(), "the first try and two more");
        assertConsole(console, "API SALES_API failed for dataset sales after 3 tries: HTTP 500: {\"error\": \"down\"}");
        assertNoReport();
    }

    @Test
    void noServerIsATemporaryFailure(CapturedOutput console) throws Exception {
        server.stop(0);
        assertExit(TEMPORARY_FAILURE, runSales(), console.getAll());
        assertConsole(console, "after 3 tries: no connection");
    }

    @Test
    void aRefusedLoginIsInvalidAndNotTriedAgain(CapturedOutput console) throws Exception {
        answer(401, "");
        assertExit(INVALID, runSales(), console.getAll());
        assertEquals(1, calls.size());
        assertConsole(console, "API SALES_API refused the login for dataset sales (HTTP 401); check report.apis.SALES_API.username"
                + " and password");
        assertPasswordIsNotShown(console);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "404 | '{\"error\": \"no such year\"}'                 | API SALES_API answered HTTP 404 for dataset sales: {\"error\": \"no such year\"}",
            "200 | '<html>oops</html>'                             | The answer of API SALES_API for dataset sales can't be used: the answer is not JSON",
            "200 | '{\"items\": []}'                               | can't be used: the answer has no data (rows: data.items)",
            "200 | '{\"data\": {\"items\": [1, 2]}}'              | can't be used: item 1 of data.items is number, not an object",
            "200 | '{\"data\": {\"items\": \"none\"}}'             | can't be used: data.items is text, not a list of objects or one object",
            "200 | '{\"data\": {\"items\": [{\"SOLD_ON\": \"31/12\"}]}}' | can't be used: row 1: SOLD_ON is '31/12', not a date"})
    void anAnswerThatCantBeUsedFailsTheReport(int status, String body, String message, CapturedOutput console) throws Exception {
        answer(status, body);
        assertExit(REPORT_FAILURE, runSales(), console.getAll());
        assertConsole(console, message);
        assertNoReport();
    }

    @Test
    void severalObjectsForOneRowFailTheReport(CapturedOutput console) throws Exception {
        writeReport(SALES_QTR, API_DEFINITION.replace(API_DATASET, "  sales: { api: SALES_API, path: /v1/sales, rows: data.items,"
                + " shape: row }\n"));
        write(TEMPLATE_FILE, "{{sales.ITEM}}\n");
        assertExit(REPORT_FAILURE, runSales(), console.getAll());
        assertConsole(console, "Dataset sales must give one row (shape: row), but gave several");
    }

    @Test
    void aTooLargeAnswerFailsTheReport(CapturedOutput console) throws Exception {
        appendSettings("      max-response-size: 10B\n");
        assertExit(REPORT_FAILURE, runSales(), console.getAll());
        assertConsole(console, "The answer of API SALES_API for dataset sales is larger than 10 bytes");
    }

    @Test
    void aReportMayMixQueriesAndApis() throws Exception {
        writeReport(SALES_QTR, CsvReportTest.CSV_DEFINITION.replace(SQL_DATASET, SQL_DATASET
                + "  totals: { api: SALES_API, path: \"/v1/totals/{REPORT_YEAR}\", shape: row }\n"));
        write(TEMPLATE_FILE, "{{#each sales}}\n{{ITEM}},{{AMOUNT}}\n{{/each}}\nTotal,{{totals.AMOUNT}}\n");
        answer(200, "{\"AMOUNT\": 720.5}");
        assertExit(SUCCESS, runSales());
        assertEquals("Laptop,700.00\r\nMouse,20.50\r\nTotal,720.5\r\n", output());
        assertEquals(List.of("/v1/totals/2025"), calls);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "'api: SALES_API, path'   | 'query: ../sql/sales.sql, api: SALES_API, path' | dataset sales: use either query or api, not both",
            "'api: SALES_API, path'   | 'api: SALES_API, datasource: SALES_DB, path'    | dataset sales: datasource is only for a query",
            "'api: SALES_API, '       | ''                                              | dataset sales: api is missing",
            "'path: \"/v1'            | 'path: \"v1'                                    | dataset sales: path: 'v1/sales?region={REGION}&from={PERIOD_START}&to={PERIOD_END}' must start with one /",
            "'{REGION}'               | '{AREA}'                                        | dataset sales: path: {AREA} is not a parameter",
            "'{PERIOD_START}'         | '{PERIOD_START:HH}'                             | dataset sales: path: 'HH' is not a format for PERIOD_START (LocalDate)",
            "'rows: data.items'       | 'rows: data items'                              | dataset sales: rows 'data items' must be field names joined by dots",
            "'api: SALES_API'         | 'api: OTHER_API'                                | This server has no API OTHER_API (report.apis); its settings contain [SALES_API]"})
    void mistakesInTheDefinition(String correct, String mistake, String problem, CapturedOutput console) throws Exception {
        String definition = API_DEFINITION.replace(correct, mistake);
        assertFalse(definition.equals(API_DEFINITION), "the mistake is not in the definition");
        writeReport(SALES_QTR, definition);
        assertExit(INVALID, runSales(), console.getAll());
        assertConsole(console, problem);
        assertEquals(List.of(), calls);
        assertExit(INVALID, checkConfig());
    }

    @Test
    void aReportWithAQueryStillNeedsItsDatasource(CapturedOutput console) throws Exception {
        writeReport(SALES_QTR, CsvReportTest.CSV_DEFINITION.replace("database:\n  datasource: SALES_DB\n", ""));
        assertExit(INVALID, runSales(), console.getAll());
        assertConsole(console, "database.datasource is missing");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "'url: \"http://localhost'  | 'url: \"http://api.example.com' | report.apis.SALES_API.url must start with https://; only localhost may use http",
            "'url: \"http://'           | 'url: \"http://me:pw@'          | report.apis.SALES_API.url must hold no login, ? or #",
            "'username: reports'        | 'username: \"\"'                | report.apis.SALES_API: set both username and password, or neither"})
    void mistakesInTheSettings(String correct, String mistake, String problem, CapturedOutput console) throws Exception {
        String settings = Files.readString(home.resolve("config/application.yaml"));
        write("config/application.yaml", settings.replace(correct, mistake));
        assertExit(INVALID, runSales(), console.getAll());
        assertConsole(console, problem);
    }

    @Test
    void aMissingPasswordVariableStopsTheEngine(CapturedOutput console) {
        System.clearProperty(PASSWORD_VARIABLE);
        assertExit(INVALID, runSales(), console.getAll());
        assertConsole(console, "report.apis.SALES_API.password uses the variable " + PASSWORD_VARIABLE + ", which is not set");
    }

    /** The test's own answers, in turn, in place of the fixture's. */
    private void answer(int status, String body) {
        synchronized (answers) {
            if (!ownAnswers) {
                answers.clear();
                ownAnswers = true;
            }
            answers.add(new Answer(status, body));
        }
    }

    private String output() throws IOException {
        return Files.readString(home.resolve(OUTPUT).resolve(CSV_FILE));
    }

    private void assertPasswordIsNotShown(CapturedOutput console) throws IOException {
        assertFalse(console.getAll().contains(PASSWORD), "the password must not be printed");
        assertFalse(log().toString().contains(PASSWORD), "the password must not be logged");
        String basic = Base64.getEncoder().encodeToString((USER + ":" + PASSWORD).getBytes(StandardCharsets.UTF_8));
        assertFalse(console.getAll().contains(basic) || log().toString().contains(basic), "the login header must not be shown");
    }
}
