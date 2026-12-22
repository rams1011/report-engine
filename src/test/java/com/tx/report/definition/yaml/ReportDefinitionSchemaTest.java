package com.tx.report.definition.yaml;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import com.tx.report.EngineSettings;
import com.tx.report.TestSettings;
import com.tx.report.definition.DefinitionValidator;
import com.tx.report.definition.ReportDefinition;
import com.tx.report.parameter.Expression;
import com.tx.report.parameter.ParameterSource;
import com.tx.report.parameter.ParameterType;
import com.tx.report.run.CommandLine;
import com.tx.report.run.ReportException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Tests that the JSON schema IntelliJ checks definitions with agrees with the engine. */
class ReportDefinitionSchemaTest {

    private static final Path SCHEMA = Path.of("schema/report-definition.schema.json");
    private static final Path DEFINITIONS = Path.of("src/test/resources/definitions");

    /** Uses every key of the format. */
    private static final String DEFINITION = """
            formatVersion: 1
            reportId: QUICKSOLVER_ALL7_YTD
            owner: finance-reports
            database:
              datasource: POLICY_DB
              connectionTimeoutSeconds: 20
              queryTimeoutSeconds: 60
              checkTimeoutSeconds: 30
              snapshot: true
            parameters:
              - { name: REPORT_YEAR,  type: Integer,    source: input, required: true, min: 2000, max: 2100 }
              - { name: COMPANIES,    type: String,     source: input, default: "01,02", multiple: true, allowed: ["01", "02"], pattern: "[0-9]{2}" }
              - { name: ACCOUNT_NAME, type: String,     source: input, sensitive: true }
              - { name: REPORT_MONTH, type: Integer,    source: fixed, value: 10, overridable: true }
              - { name: COMPANY_CD,   type: String,     source: fixed, value: "01" }
              - { name: DIA_RATE,     type: BigDecimal, source: environment }
              - { name: YTD_START,    type: LocalDate,  source: lookup, query: ../sql/ytd-start.sql, datasource: OTHER_DB }
              - { name: YTD_END,      type: LocalDate,  source: derived, expression: "yearEnd(REPORT_YEAR)" }
              - { name: RUN_TIMESTAMP, type: LocalDateTime, source: system }
            datasets:
              totals: { query: ../sql/all7-dwp-totals.sql, shape: row }
              dwp:    { query: ../sql/all7-dwp.sql, datasource: OTHER_DB, shape: rows }
            output:
              type: EXCEL
              template: ../templates/quicksolver-all7-ytd.xlsx
              fileName: "quicksolver_all7_ytd_{REPORT_YEAR}_{RUN_TIMESTAMP:yyyyMMddHHmmss}.xlsx"
              maxRows: 5000
              whenEmpty: SKIP
              textFormats: { date: MM/dd/yyyy, dateTime: "MM/dd/yyyy HH:mm:ss", time: "HH:mm" }
            destination: { target: FINANCE_REPORTS, path: "all7/{REPORT_YEAR}" }
            """;
    private static final String DESTINATION = "destination: { target: FINANCE_REPORTS, path: \"all7/{REPORT_YEAR}\" }";

    @TempDir
    Path folder;
    private JsonNode json;
    private Schema schema;

    @BeforeEach
    void readSchema() throws Exception {
        String text = Files.readString(SCHEMA);
        json = new JsonMapper().readTree(text);
        schema = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_7).getSchema(text);
    }

    @Test
    void bothAcceptACorrectDefinition() {
        assertEquals(List.of(), schema.validate(DEFINITION, InputFormat.YAML));
        assertDoesNotThrow(() -> engineCheck(DEFINITION));
    }

    @ParameterizedTest
    @ValueSource(strings = {"//fileserver/reports/{REPORT_ENV}/all7/{REPORT_YEAR}", "D:/reports/uat/all7",
            "//reports-{REPORT_ENV}/finance"})
    void bothAcceptAFolderOfTheReportsOwn(String folder) throws Exception {
        String definition = DEFINITION.replace(DESTINATION, "destination: { folder: \"" + folder + "\" }")
                .replace("fileName: \"quicksolver", "fileName: \"{REPORT_ENV}_quicksolver");
        assertEquals(List.of(), schema.validate(definition, InputFormat.YAML));
        ReportDefinition.Destination destination = engineCheck(definition).destination();
        assertEquals(folder, destination.folder());
        assertNull(destination.target());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{ target: FINANCE_REPORTS, folder: \"D:/reports\" }",
            "{ folder: \"D:/reports\", path: \"all7\" }",
            "{ folder: \"reports/{REPORT_YEAR}\" }",
            "{ folder: \"//{REPORT_YEAR}/share\" }",
            "{ folder: \"D:\" }",
            "{ path: \"all7\" }",
            "{ }"})
    void bothRefuseTheSameDestinationMistakes(String mistake) {
        String definition = DEFINITION.replace(DESTINATION, "destination: " + mistake);
        assertFalse(schema.validate(definition, InputFormat.YAML).isEmpty(), "the schema accepts it");
        assertThrows(ReportException.class, () -> engineCheck(definition), "the engine accepts it");
    }

    @Test
    void theSchemaAcceptsEveryTestDefinition() throws Exception {
        // Whole files, as people write them in IntelliJ; a definition added to the folder is checked too.
        try (var files = Files.walk(DEFINITIONS)) {
            List<Path> reports = files.filter(file -> file.toString().endsWith(".yaml")).sorted().toList();
            assertFalse(reports.isEmpty(), "no definitions in " + DEFINITIONS);
            for (Path report : reports) {
                assertEquals(List.of(), schema.validate(Files.readString(report), InputFormat.YAML), report.toString());
            }
        }
    }

    @Test
    void theOutputTypeCanBeLeftOut() throws Exception {
        String definition = DEFINITION.replace("  type: EXCEL\n", "");
        assertNotEquals(DEFINITION, definition);
        assertEquals(List.of(), schema.validate(definition, InputFormat.YAML));
        assertEquals(ReportDefinition.OutputType.EXCEL, engineCheck(definition).output().type());
    }

    /** The same definition as a CSV file. */
    private static final String CSV_DEFINITION = DEFINITION.replace("""
              type: EXCEL
              template: ../templates/quicksolver-all7-ytd.xlsx
              fileName: "quicksolver_all7_ytd_{REPORT_YEAR}_{RUN_TIMESTAMP:yyyyMMddHHmmss}.xlsx"
            """, """
              type: CSV
              template: ../templates/quicksolver-all7-ytd.csv.tmpl
              fileName: "quicksolver_all7_ytd_{REPORT_YEAR}_{RUN_TIMESTAMP:yyyyMMddHHmmss}.csv"
              csv: { delimiter: TAB, encoding: windows-1252, bom: false, lineEnding: LF, protectFormulas: false }
            """);

    @Test
    void bothAcceptACsvDefinition() throws Exception {
        assertNotEquals(DEFINITION, CSV_DEFINITION);
        assertEquals(List.of(), schema.validate(CSV_DEFINITION, InputFormat.YAML));
        ReportDefinition.Csv csv = engineCheck(CSV_DEFINITION).output().csv();
        assertEquals(new ReportDefinition.Csv(ReportDefinition.Delimiter.TAB, ReportDefinition.Encoding.WINDOWS_1252, false,
                ReportDefinition.LineEnding.LF, false), csv);
    }

    @Test
    void aCsvFileNeedsNoTemplate() {
        // Only the engine knows that this one has two datasets, where a CSV file without a template takes one.
        String definition = CSV_DEFINITION.replace("  template: ../templates/quicksolver-all7-ytd.csv.tmpl\n", "");
        assertNotEquals(CSV_DEFINITION, definition);
        assertEquals(List.of(), schema.validate(definition, InputFormat.YAML));
        ReportException refused = assertThrows(ReportException.class, () -> engineCheck(definition));
        assertTrue(refused.getMessage().endsWith("  - output.template is missing; without a template a CSV report has"
                + " exactly one dataset, but this one has 2"), refused.getMessage());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "yyyyMMddHHmmss}.csv               | yyyyMMddHHmmss}.xlsx",
            "maxRows: 5000                     | maxRows: 1000001",
            "maxRows: 5000                     | maxRow: 5000",
            "delimiter: TAB                    | delimiter: TABS",
            "encoding: windows-1252            | encoding: latin1",
            "lineEnding: LF                    | lineEnding: CR",
            "bom: false                        | bom: maybe",
            "protectFormulas: false            | protectFormula: false",
            "type: CSV                         | type: EXCEL"})
    void bothRefuseTheSameCsvMistakes(String correct, String mistake) {
        String definition = CSV_DEFINITION.replace(correct, mistake);
        assertNotEquals(CSV_DEFINITION, definition, "the mistake is not in the definition");
        assertFalse(schema.validate(definition, InputFormat.YAML).isEmpty(), "the schema accepts it");
        assertThrows(ReportException.class, () -> engineCheck(definition), "the engine accepts it");
    }

    /** The same definition with its rows from an API, and so without a database of its own. */
    private static final String API_DEFINITION = DEFINITION
            .replace("""
                    database:
                      datasource: POLICY_DB
                      connectionTimeoutSeconds: 20
                      queryTimeoutSeconds: 60
                      checkTimeoutSeconds: 30
                      snapshot: true
                    """, "")
            .replace("""
                      totals: { query: ../sql/all7-dwp-totals.sql, shape: row }
                      dwp:    { query: ../sql/all7-dwp.sql, datasource: OTHER_DB, shape: rows }
                    """, """
                      totals: { api: POLICY_API, path: "/v1/all7/totals/{REPORT_YEAR}", shape: row }
                      dwp:    { api: POLICY_API, path: "/v1/all7/dwp?year={REPORT_YEAR}&to={YTD_END:yyyyMMdd}", rows: data.items, dates: [PREMIUM_MONTH] }
                    """);

    @Test
    void bothAcceptAnApiDefinitionWithoutADatabase() throws Exception {
        assertFalse(API_DEFINITION.contains("database:") || API_DEFINITION.contains("query: ../sql/all7-dwp.sql"));
        assertEquals(List.of(), schema.validate(API_DEFINITION, InputFormat.YAML));
        String queryWithItsOwnDatabase = API_DEFINITION.replace("totals: { api: POLICY_API, path: \"/v1/all7/totals/{REPORT_YEAR}\", shape: row }",
                "totals: { query: ../sql/all7-dwp-totals.sql, datasource: OTHER_DB, shape: row }");
        assertNotEquals(API_DEFINITION, queryWithItsOwnDatabase);
        assertEquals(List.of(), schema.validate(queryWithItsOwnDatabase, InputFormat.YAML), "a query with its own datasource");
        engineCheck(queryWithItsOwnDatabase);
        ReportDefinition.Dataset dwp = engineCheck(API_DEFINITION).datasets().get(1);
        assertEquals(new ReportDefinition.ApiCall("POLICY_API", "/v1/all7/dwp?year={REPORT_YEAR}&to={YTD_END:yyyyMMdd}", "data.items",
                List.of("PREMIUM_MONTH")), dwp.api());
    }

    @ParameterizedTest
    @ValueSource(strings = {"[\"PREMIUM_MONTH:dd/MM/yyyy\"]", "[PREMIUM_MONTH:dd/MM/yyyy]", "[\"PREMIUM_MONTH:MM/dd/yyyy hh:mm a\"]"})
    void bothAcceptADateFieldWithItsPattern(String dates) throws Exception {
        String definition = API_DEFINITION.replace("dates: [PREMIUM_MONTH]", "dates: " + dates);
        assertNotEquals(API_DEFINITION, definition);
        assertEquals(List.of(), schema.validate(definition, InputFormat.YAML));
        String entry = engineCheck(definition).datasets().get(1).api().dates().get(0);
        assertTrue(entry.startsWith("PREMIUM_MONTH:") && entry.length() > "PREMIUM_MONTH:".length(), entry);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "'path: \"/v1/all7/totals'           | 'path: \"v1/all7/totals'",
            "'path: \"/v1/all7/totals'           | 'path: \"//v1/all7/totals'",
            "'path: \"/v1/all7/totals'           | 'path: \"/v1/all7/totals#x'",
            "'totals: { api: POLICY_API, '        | 'totals: { query: ../sql/all7-dwp-totals.sql, api: POLICY_API, '",
            "'totals: { api: POLICY_API, '        | 'totals: { sql: SELECT 1, api: POLICY_API, '",
            "'totals: { api: POLICY_API, '        | 'totals: { api: POLICY_API, datasource: OTHER_DB, '",
            "'totals: { api: POLICY_API, '        | 'totals: { '",
            "'rows: data.items'                   | 'rows: data..items'",
            "'dates: [PREMIUM_MONTH]'             | 'dates: [\"1st\"]'",
            "'dates: [PREMIUM_MONTH]'             | 'dates: [\"PREMIUM_MONTH: \"]'",
            "'dates: [PREMIUM_MONTH]'             | 'dates: [\"PREMIUM MONTH:dd/MM/yyyy\"]'",
            "'query: ../sql/ytd-start.sql, datasource: OTHER_DB' | 'query: ../sql/ytd-start.sql'",
            "'totals: { api: POLICY_API, path: \"/v1/all7/totals/{REPORT_YEAR}\", shape: row }' | 'totals: { query: ../sql/all7-dwp-totals.sql, shape: row }'"})
    void bothRefuseTheSameApiMistakes(String correct, String mistake) {
        String definition = API_DEFINITION.replace(correct, mistake);
        assertNotEquals(API_DEFINITION, definition, "the mistake is not in the definition");
        assertFalse(schema.validate(definition, InputFormat.YAML).isEmpty(), "the schema accepts it");
        assertThrows(ReportException.class, () -> engineCheck(definition), "the engine accepts it");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "owner: finance-reports            | ownr: finance-reports",
            "owner: finance-reports            | 'owner: \" \"'",
            "formatVersion: 1                  | formatVersion: 2",
            "queryTimeoutSeconds: 60           | queryTimeoutSeconds: 0",
            "connectionTimeoutSeconds: 20      | connectionTimeoutSeconds: 0",
            "checkTimeoutSeconds: 30           | checkTimeoutSeconds: 0",
            "snapshot: true                    | snapshot: yes please",
            "snapshot: true                    | snapshots: true",
            "name: REPORT_YEAR,                | name: 2REPORT_YEAR,",
            "name: ACCOUNT_NAME                | name: REPORT_ID",
            "type: BigDecimal                  | type: Decimal",
            "source: environment               | source: server",
            "source: environment               | 'source: environment, required: true'",
            "source: environment               | 'source: environment, default: 1'",
            "source: environment               | 'source: environment, value: 1'",
            "source: environment               | 'source: environment, overridable: true'",
            "source: environment               | 'source: environment, expression: yearEnd(REPORT_YEAR)'",
            "source: environment               | 'source: environment, query: ../sql/a.sql'",
            "source: environment               | 'source: environment, sql: SELECT 1'",
            "source: environment               | 'source: environment, datasource: OTHER_DB'",
            "'query: ../sql/ytd-start.sql,'    | 'query: ../sql/ytd-start.sql, sql: SELECT 1,'",
            "'query: ../sql/ytd-start.sql,'    | 'sql: \"\",'",
            "'query: ../sql/all7-dwp.sql,'     | 'query: ../sql/all7-dwp.sql, sql: SELECT 1,'",
            "source: environment               | source: fixed",
            "source: environment               | source: lookup",
            "source: environment               | source: derived",
            "source: environment               | source: system",
            "'LocalDateTime, source: system'   | 'LocalDate, source: system'",
            "'value: 10, overridable: true'    | 'overridable: true'",
            "'source: derived, expression: \"yearEnd(REPORT_YEAR)\"' | 'source: derived'",
            "'source: lookup, query: ../sql/ytd-start.sql, ' | 'source: lookup, '",
            "'min: 2000, max: 2100'           | 'min: 2000, max: 2100, pattern: \"[0-9]+\"'",
            "'default: \"01,02\", multiple'    | multiple",
            "'query: ../sql/ytd-start.sql,'       | 'query: ../sql/ytd-start.sql, multiple: true,'",
            "sensitive: true                   | 'sensitive: true, min: 1'",
            "'min: 2000'                       | 'min: 2000, pattern: \"[0-9]+\"'",
            "shape: rows                       | shape: list",
            "'query: ../sql/all7-dwp-totals.sql, ' | ''",
            "type: EXCEL                       | type: CSV",
            "type: EXCEL                       | type: PDF",
            "yyyyMMddHHmmss}.xlsx              | yyyyMMddHHmmss}.xls",
            "fileName: \"quicksolver           | fileName: \"a/quicksolver",
            "maxRows: 5000                     | maxRows: 2000000",
            "whenEmpty: SKIP                   | whenEmpty: IGNORE",
            "time: \"HH:mm\"                   | tme: \"HH:mm\"",
            "target: FINANCE_REPORTS,          | ''",
            "path: \"all7/                     | path: \"../",
            "path: \"all7/                     | path: \"/all7/",
            "path: \"all7/                     | path: \"all7//",
            "path: \"all7/                     | path: \"C:/",
            "template: ../templates/quicksolver-all7-ytd.xlsx | ''"})
    void bothRefuseTheSameMistakes(String correct, String mistake) {
        String definition = DEFINITION.replace(correct, mistake);
        assertNotEquals(DEFINITION, definition, "the mistake is not in the definition");
        assertFalse(schema.validate(definition, InputFormat.YAML).isEmpty(), "the schema accepts it");
        assertThrows(ReportException.class, () -> engineCheck(definition), "the engine accepts it");
    }

    @Test
    void everyKeyIsInTheSchemaWithAHelpText() {
        assertKeys(YamlReportDefinitionStore.Report.class, "/properties");
        assertKeys(YamlReportDefinitionStore.Parameter.class, "/definitions/parameter/properties");
        assertKeys(YamlReportDefinitionStore.Dataset.class, "/definitions/dataset/properties");
        assertKeys(YamlReportDefinitionStore.Output.class, "/definitions/output/properties");
        assertKeys(YamlReportDefinitionStore.TextFormats.class, "/definitions/output/properties/textFormats/properties");
        assertKeys(YamlReportDefinitionStore.Csv.class, "/definitions/csvSettings/properties");
        assertKeys(YamlReportDefinitionStore.Destination.class, "/definitions/destination/properties");
    }

    @Test
    void everyRuleBetweenKeysIsANotThatIntelliJDoesNotSuggestFrom() {
        // IntelliJ suggests keys and values from every if/then/else, oneOf and anyOf branch, whatever the data: under
        // output it offered the report's own keys, and for a parameter's type only LocalDateTime. So each key is
        // declared once, in its block's properties, and rules between keys are written only as 'not', which IntelliJ
        // does not suggest from.
        List<String> problems = new ArrayList<>();
        intelliJSafe(json, "", false, problems);
        assertEquals(List.of(), problems);
    }

    /** Collects the schema rules that IntelliJ would suggest wrong keys or values from, such as {@code if} or {@code oneOf}. */
    private static void intelliJSafe(JsonNode schema, String path, boolean insideNot, List<String> problems) {
        if (!schema.isObject()) {
            return;
        }
        for (String keyword : schema.propertyNames()) {
            JsonNode value = schema.get(keyword);
            String at = path + "/" + keyword;
            switch (keyword) {
                case "if", "then", "else", "oneOf" -> problems.add(at + ": write the rule as 'not'");
                case "anyOf" -> {
                    if (!insideNot) {
                        problems.add(at + ": only inside 'not'");
                    }
                    value.forEach(branch -> intelliJSafe(branch, at, true, problems));
                }
                case "allOf" -> {
                    for (JsonNode entry : value) {
                        boolean rule = entry.has("not") && !entry.has("properties");
                        boolean reference = entry.has("$ref") && entry.size() == 1;
                        if (!insideNot && !rule && !reference) {
                            problems.add(at + ": only 'not' rules or one $ref");
                        }
                        intelliJSafe(entry, at, insideNot, problems);
                    }
                }
                case "not" -> intelliJSafe(value, at, true, problems);
                case "propertyNames" -> {
                    if (value.has("enum")) {
                        problems.add(at + ": IntelliJ offers its values as keys; declare the keys in properties");
                    }
                    intelliJSafe(value, at, insideNot, problems);
                }
                case "properties", "definitions" -> value.propertyNames().forEach(
                        name -> intelliJSafe(value.get(name), at + "/" + name, insideNot, problems));
                case "items", "additionalProperties" -> intelliJSafe(value, at, insideNot, problems);
                default -> { }
            }
        }
    }

    @Test
    void everyChoiceIsInTheSchema() {
        assertChoices(ParameterType.values(), ParameterType::label, "/definitions/parameter/properties/type");
        assertChoices(ParameterSource.values(), ParameterSource::label, "/definitions/parameter/properties/source");
        assertChoices(ReportDefinition.Shape.values(), ReportDefinition.Shape::label, "/definitions/dataset/properties/shape");
        assertChoices(ReportDefinition.OutputType.values(), Enum::name, "/definitions/output/properties/type");
        assertChoices(ReportDefinition.WhenEmpty.values(), Enum::name, "/definitions/output/properties/whenEmpty");
        assertChoices(ReportDefinition.Delimiter.values(), ReportDefinition.Delimiter::label, "/definitions/csvSettings/properties/delimiter");
        assertChoices(ReportDefinition.Encoding.values(), ReportDefinition.Encoding::label, "/definitions/csvSettings/properties/encoding");
        assertChoices(ReportDefinition.LineEnding.values(), Enum::name, "/definitions/csvSettings/properties/lineEnding");
        assertEquals(CommandLine.RESERVED, strings(json.at("/definitions/name/not/enum")));
        assertEquals(ReportDefinition.Output.DEFAULT_MAX_ROWS, json.at("/definitions/output/properties/maxRows/default").intValue());
    }

    @Test
    void everyFunctionIsInTheHelpText() {
        String help = json.at("/definitions/parameter/properties/expression/description").asString();
        String message = assertThrows(IllegalArgumentException.class, () -> Expression.parse("nothing(1)")).getMessage();
        for (String function : message.substring(message.indexOf("use one of ") + 11).split(", ")) {
            assertTrue(help.contains(function + "("), function);
        }
    }

    /** Reads and checks a definition as a run does, with files that all exist. */
    private ReportDefinition engineCheck(String definition) throws Exception {
        Files.createDirectories(folder.resolve("reports"));
        Files.writeString(folder.resolve("reports/QUICKSOLVER_ALL7_YTD.yaml"), definition);
        EngineSettings settings = TestSettings.settings(folder);
        ReportDefinition report = new YamlReportDefinitionStore(settings).load("QUICKSOLVER_ALL7_YTD");
        byte[] template;
        try (InputStream in = getClass().getResourceAsStream("/templates/quicksolver-all7-ytd.xlsx")) {
            template = in.readAllBytes();
        }
        new DefinitionValidator(name -> name.endsWith(".xlsx") ? template : "SELECT 1 AS ONE".getBytes(StandardCharsets.UTF_8))
                .validate("QUICKSOLVER_ALL7_YTD", report);
        return report;
    }

    /** Asserts that the schema has the record's keys, each with help text. */
    private void assertKeys(Class<? extends Record> type, String path) {
        Set<String> keys = new TreeSet<>();
        Arrays.stream(type.getRecordComponents()).forEach(component -> {
            JsonProperty renamed = component.getAccessor().getAnnotation(JsonProperty.class);
            keys.add(renamed == null ? component.getName() : renamed.value());
        });
        JsonNode properties = json.at(path);
        assertEquals(keys, new TreeSet<>(properties.propertyNames()), path);
        for (String key : keys) {
            JsonNode property = properties.get(key);
            JsonNode described = property.has("$ref") ? json.at(property.get("$ref").asString().substring(1)) : property;
            assertTrue(described.has("description"), path + "/" + key + " has no help text");
        }
    }

    /** Asserts that the schema allows the same choices as the engine. */
    private <T> void assertChoices(T[] values, Function<T, String> label, String path) {
        assertEquals(new HashSet<>(Arrays.stream(values).map(label).toList()), strings(json.at(path + "/enum")), path);
    }

    /** Returns the texts of a JSON array. */
    private static Set<String> strings(JsonNode array) {
        Set<String> strings = new HashSet<>();
        array.forEach(item -> strings.add(item.asString()));
        return strings;
    }
}
