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

class ConfigurationCheckTest extends EngineFixture {

    @Test
    void aCorrectConfigurationGivesExitCode0AndNoReport(CapturedOutput console) throws Exception {
        assertExit(SUCCESS, checkConfig());
        assertOut(console, "SALES_QTR: OK");
        assertNoReport();
    }

    @Test
    void everyReportIsCheckedAndLoggedUnderItsOwnId(CapturedOutput console) throws Exception {
        writeReport("A_BROKEN", "formatVersion: 1\nnonsense: true");
        writeReport("B_BROKEN", DEFINITION.replace(SALES_QTR, "B_BROKEN").replace("owner: finance", "owner:"));
        assertExit(INVALID, checkConfig());
        assertOut(console, "nonsense", "owner is missing", "SALES_QTR: OK", "Reports checked: 3, with problems: 2");
        for (String id : List.of("A_BROKEN", "B_BROKEN", SALES_QTR)) {
            assertTrue(log().stream().anyMatch(line -> line.at("/report/id").asString().equals(id)
                    && line.at("/message").asString().startsWith(id + ":")), id);
        }
    }

    @Test
    void oneReportCanBeCheckedAlone() throws Exception {
        writeReport("BROKEN", "nonsense");
        assertExit(SUCCESS, checkConfig("--REPORT_ID=" + SALES_QTR));
        assertExit(INVALID, checkConfig("--REPORT_ID=BROKEN"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "source: fixed, value: 007 | source: fixed                                 | REGION: value is missing",
            "source: fixed, value: 007 | source: environment                           | report.parameters.REGION is not in this server's settings",
            "source: fixed, value: 007 | 'source: fixed, value: 007, query: x.sql'     | REGION: query and datasource are only for source lookup",
            "source: fixed, value: 007 | 'source: lookup, query: ../sql/none.sql'         | none.sql does not exist",
            "source: fixed, value: 007 | 'source: lookup, query: ../sql/sales.sql'        | uses :PERIOD_START, which is not a parameter defined above REGION",
            "source: fixed, value: 007 | 'source: input, overridable: true'            | REGION: overridable is only for source fixed",
            "source: fixed, value: 007 | 'source: input, multiple: true'               | must be required or have a default",
            "source: fixed, value: 007 | 'source: fixed, value: x, allowed: [a, b]'    | REGION: 'x' is not one of a, b",
            "source: fixed, value: 007 | 'source: fixed, value: x, pattern: \"[a\"'    | REGION: Unclosed character class",
            "min: 1, max: 4            | 'min: 4, max: 1'                              | REPORT_QUARTER: min is greater than max",
            "name: REGION              | name: CHECK_CONFIG                            | CHECK_CONFIG is used by the engine itself",
            "'quarterStart(REPORT_YEAR, REPORT_QUARTER)' | 'format(REPORT_YEAR, ''yyyy'')' | PERIOD_START: ",
            "query: ../sql/sales.sql      | 'query: ../sql/sales.sql, datasource: NO_DB'     | This server has no data source NO_DB",
            "query: ../sql/sales.sql      | 'query: ../sql/sales.sql, shape: rwo'            | dataset sales: shape 'rwo' is not known; use one of rows, row",
            "type: TEMPLATE            | 'type: TEMPLATE\n  maxRows: 0'                | output.maxRows must be from 1 to 1048576",
            "type: TEMPLATE            | 'type: TEMPLATE\n  whenEmpty: STOP'           | output.whenEmpty 'STOP' is not known; use one of PRODUCE, SKIP, FAIL",
            "target: SALES_REPORTS     | target: OTHER                                 | This environment has no destination OTHER; its settings contain [SALES_REPORTS]",
            "target: SALES_REPORTS     | path: x                                       | destination.target is missing",
            "target: SALES_REPORTS     | 'target: SALES_REPORTS, path: ../x'           | destination.path: '..' is not a folder name",
            "target: SALES_REPORTS     | 'target: SALES_REPORTS, path: \"a/{B}\"'      | destination.path: {B} is not a parameter",
            "max: 2100                 | 'max: 2100, sensitive: true'                  | PERIOD_START: uses REPORT_YEAR, which is sensitive",
            "max: 2100                 | 'max: 2100, sensitive: true'                  | REPORT_YEAR is sensitive and can't be part of a file or folder name",
            "datasource: SALES_DB      | datasource: OTHER_DB                          | OTHER_DB"})
    void findsMistakesInADefinition(String original, String replacement, String message, CapturedOutput console) throws Exception {
        String changed = DEFINITION.replace(original, replacement);
        assertFalse(changed.equals(DEFINITION), "the mistake is not in the definition");
        writeReport(SALES_QTR, changed);
        assertExit(INVALID, checkConfig());
        assertOut(console, message);
    }

    @Test
    void findsAnUnknownNameInTheTemplate(CapturedOutput console) throws Exception {
        // The template still says {{REGION}}, outside its repeated row. Names inside are only checked by a run with data.
        writeReport(SALES_QTR, DEFINITION.replace("REGION", "AREA"));
        writeSql("sales.sql", QUERY.replace("REGION", "AREA"));
        assertExit(INVALID, checkConfig());
        assertOut(console, "templates/sales.xlsx could not be filled");
        assertOut(console, "REGION");
    }

    @Test
    void findsAnUnreachableDatabase(CapturedOutput console) throws Exception {
        settings(UNREACHABLE_DATABASE);
        assertExit(INVALID, checkConfig());
        assertOut(console, "no connection to data source SALES_DB");
    }

    @Test
    void findsADestinationThatCannotBeUsed(CapturedOutput console) throws Exception {
        Files.writeString(home.resolve(OUTPUT), "a file, not a folder");
        assertExit(INVALID, checkConfig());
        assertOut(console, "SALES_QTR: can't write to destination SALES_REPORTS");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "--CHECK_CONFIG=yes                        | CHECK_CONFIG must be true or false",
            "--CHECK_CONFIG=true --REPORT_YEAR=2025    | does not use report parameters; remove REPORT_YEAR"})
    void wrongArgumentsGiveExitCode3(String arguments, String message, CapturedOutput console) {
        assertExit(INVALID, run(arguments.trim().split(" ")));
        assertOut(console, message);
    }
}
