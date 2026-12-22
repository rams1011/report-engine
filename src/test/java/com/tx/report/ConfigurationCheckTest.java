package com.tx.report;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.system.CapturedOutput;

import java.nio.file.Files;
import java.util.List;

import static com.tx.report.run.ExitCode.SUCCESS;
import static com.tx.report.run.ExitCode.INVALID;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The configuration check, on the All7 YTD report. */
class ConfigurationCheckTest extends EngineFixture {

    @Test
    void aCorrectConfigurationGivesExitCode0AndNoReport(CapturedOutput console) throws Exception {
        assertExit(SUCCESS, checkConfig());
        assertOut(console, "QUICKSOLVER_ALL7_YTD: OK");
        assertNoReport();
    }

    @Test
    void everyReportIsCheckedAndLoggedUnderItsOwnId(CapturedOutput console) throws Exception {
        writeReport("A_BROKEN", "formatVersion: 1\nnonsense: true");
        writeReport("B_BROKEN", DEFINITION.replace(ALL7_YTD, "B_BROKEN").replace("owner: finance-reports", "owner:"));
        assertExit(INVALID, checkConfig());
        assertOut(console, "nonsense", "owner is missing", "QUICKSOLVER_ALL7_YTD: OK", "Reports checked: 3, with problems: 2");
        for (String id : List.of("A_BROKEN", "B_BROKEN", ALL7_YTD)) {
            assertTrue(log().stream().anyMatch(line -> line.at("/report/id").asString().equals(id)
                    && line.at("/message").asString().startsWith(id + ":")), id);
        }
    }

    @Test
    void oneReportCanBeCheckedAlone() throws Exception {
        writeReport("BROKEN", "nonsense");
        assertExit(SUCCESS, checkConfig("--REPORT_ID=" + ALL7_YTD));
        assertExit(INVALID, checkConfig("--REPORT_ID=BROKEN"));
    }

    /** The definition of YTD_THROUGH, which most of the mistakes change. */
    private static final String YTD_THROUGH = "source: derived, expression: \"format(YTD_END, 'MM/yyyy')\"";

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "source: fixed                                | YTD_THROUGH: value is missing",
            "source: environment                          | report.parameters.YTD_THROUGH is not in this server's settings",
            "'source: fixed, value: 10/2026, query: x.sql' | YTD_THROUGH: query, sql and datasource are only for source lookup",
            "'source: fixed, value: 10/2026, sql: SELECT 1' | YTD_THROUGH: query, sql and datasource are only for source lookup",
            "'source: lookup'                             | YTD_THROUGH: query is missing",
            "'source: lookup, sql: \"\"'                  | YTD_THROUGH: sql must be a SELECT query",
            "'source: lookup, sql: DELETE FROM premium'   | YTD_THROUGH: sql must be a SELECT query",
            "'source: lookup, sql: \"SELECT :RUN_DATE\"'  | 'YTD_THROUGH: sql uses :RUN_DATE, which is not a parameter defined above YTD_THROUGH'",
            "'source: lookup, sql: SELECT 1, query: ../sql/all7-dwp.sql' | 'YTD_THROUGH: use either query (a SQL file) or sql (the SQL itself), not both'",
            "'source: lookup, query: ../sql/none.sql'     | none.sql does not exist",
            "'source: input, overridable: true'           | YTD_THROUGH: overridable is only for source fixed",
            "'source: input, multiple: true'              | must be required or have a default",
            "'source: fixed, value: x, allowed: [a, b]'   | YTD_THROUGH: 'x' is not one of a, b",
            "'source: fixed, value: x, pattern: \"[a\"'   | YTD_THROUGH: Unclosed character class"})
    void findsMistakesInAParameter(String replacement, String message, CapturedOutput console) throws Exception {
        assertTrue(DEFINITION.contains(YTD_THROUGH), "the fixture's definition has changed");
        writeReport(ALL7_YTD, DEFINITION.replace(YTD_THROUGH, replacement));
        assertExit(INVALID, checkConfig());
        assertOut(console, message);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "'source: derived, expression: \"yearStart(REPORT_YEAR)\"' | 'source: lookup, query: ../sql/all7-dwp-totals.sql' | which is not a parameter defined above YTD_START",
            "min: 1, max: 12           | 'min: 12, max: 1'                             | REPORT_MONTH: min is greater than max",
            "name: YTD_THROUGH         | name: CHECK_CONFIG                            | CHECK_CONFIG is used by the engine itself",
            "'yearStart(REPORT_YEAR)'  | 'format(REPORT_YEAR, ''yyyy'')'               | YTD_START: ",
            "query: ../sql/all7-dwp.sql | 'query: ../sql/all7-dwp.sql, datasource: NO_DB' | This server has no data source NO_DB",
            "query: ../sql/all7-dwp.sql | 'sql: SELECT 1 AS A, query: ../sql/all7-dwp.sql' | 'dataset dwp: use either query (a SQL file) or sql (the SQL itself), not both'",
            "query: ../sql/all7-dwp.sql | 'sql: \"SELECT 1; DROP TABLE premium\"'  | dataset dwp: sql must be a single query",
            "query: ../sql/all7-dwp.sql | 'sql: \"SELECT :NONE AS A\"'             | 'dataset dwp: sql uses :NONE, which is not a parameter'",
            "query: ../sql/all7-dwp.sql | 'sql: \"SELECT 1 AS A -- one FROM x\"'   | dataset dwp: sql is one line",
            "query: ../sql/all7-dwp.sql | 'query: ../sql/all7-dwp.sql, shape: rwo'     | dataset dwp: shape 'rwo' is not known; use one of rows, row",
            "type: EXCEL            | 'type: EXCEL\n  maxRows: 0'                | output.maxRows must be from 1 to 1048576",
            "type: EXCEL            | 'type: EXCEL\n  whenEmpty: STOP'           | output.whenEmpty 'STOP' is not known; use one of PRODUCE, SKIP, FAIL",
            "target: FINANCE_REPORTS   | target: OTHER                                 | This environment has no destination OTHER; its settings contain [FINANCE_REPORTS]",
            "target: FINANCE_REPORTS   | path: x                                       | destination needs a target",
            "target: FINANCE_REPORTS   | 'target: FINANCE_REPORTS, path: ../x'         | destination.path: '..' is not a folder name",
            "target: FINANCE_REPORTS   | 'target: FINANCE_REPORTS, path: \"a/{B}\"'    | destination.path: {B} is not a parameter",
            "max: 2100                 | 'max: 2100, sensitive: true'                  | YTD_START: uses REPORT_YEAR, which is sensitive",
            "max: 2100                 | 'max: 2100, sensitive: true'                  | REPORT_YEAR is sensitive and can't be part of a file or folder name",
            "datasource: POLICY_DB     | datasource: OTHER_DB                          | OTHER_DB"})
    void findsMistakesInADefinition(String original, String replacement, String message, CapturedOutput console) throws Exception {
        String changed = DEFINITION.replace(original, replacement);
        assertFalse(changed.equals(DEFINITION), "the mistake is not in the definition");
        writeReport(ALL7_YTD, changed);
        assertExit(INVALID, checkConfig());
        assertOut(console, message);
    }

    @Test
    void findsAnUnknownNameInTheTemplate(CapturedOutput console) throws Exception {
        // The template still says {{YTD_THROUGH}}, outside its repeated rows. Names inside are only checked by a run with data.
        writeReport(ALL7_YTD, DEFINITION.replace("YTD_THROUGH", "YTD_UNTIL"));
        assertExit(INVALID, checkConfig());
        assertOut(console, "templates/quicksolver-all7-ytd.xlsx could not be filled");
        assertOut(console, "YTD_THROUGH");
    }

    @Test
    void findsAMisspeltFormatInTheTemplateBeforeAnyQuery(CapturedOutput console) throws Exception {
        templateCells("A2", "Through {{YTD_END:yyyy-ll}} {{1YEAR}}");
        assertExit(INVALID, checkConfig());
        assertOut(console, "templates/quicksolver-all7-ytd.xlsx, NewSolutionData!A2: '{{1YEAR}}' is not a placeholder");
        assertOut(console, "templates/quicksolver-all7-ytd.xlsx, NewSolutionData!A2: {{YTD_END:yyyy-ll}}: 'yyyy-ll' is neither"
                + " a number format such as 0.00 nor a date format such as yyyy-MM-dd");
        execute("DROP TABLE premium");
        assertExit(INVALID, runAll7(), "the template is checked before the query, which would fail");
        assertNoReport();
    }

    @Test
    void findsAnUnreachableDatabase(CapturedOutput console) throws Exception {
        settings(UNREACHABLE_DATABASE);
        assertExit(INVALID, checkConfig());
        assertOut(console, "no connection to data source POLICY_DB");
    }

    @Test
    void findsADestinationThatCannotBeUsed(CapturedOutput console) throws Exception {
        Files.writeString(home.resolve(OUTPUT), "a file, not a folder");
        assertExit(INVALID, checkConfig());
        assertOut(console, "QUICKSOLVER_ALL7_YTD: can't write to destination FINANCE_REPORTS");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "--CHECK_CONFIG=yes                        | CHECK_CONFIG must be true or false",
            "--CHECK_CONFIG=true --REPORT_YEAR=2026    | does not use report parameters; remove REPORT_YEAR"})
    void wrongArgumentsGiveExitCode3(String arguments, String message, CapturedOutput console) {
        assertExit(INVALID, run(arguments.trim().split(" ")));
        assertOut(console, message);
    }
}
