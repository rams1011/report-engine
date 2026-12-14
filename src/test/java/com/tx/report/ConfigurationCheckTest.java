package com.tx.report;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.system.CapturedOutput;

import java.nio.file.Files;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigurationCheckTest extends EngineFixture {

    @Test
    void aCorrectConfigurationGivesExitCode0AndNoReport(CapturedOutput console) throws Exception {
        assertEquals(0, run("--CHECK_CONFIG=true"));
        assertTrue(console.getOut().contains("SALES_QTR: OK"), console.getOut());
        assertEquals(List.of(), files("output"));
    }

    @Test
    void everyReportIsCheckedAndLoggedUnderItsOwnId(CapturedOutput console) throws Exception {
        write("definitions/reports/A_BROKEN.yaml", "formatVersion: 1\nnonsense: true");
        write("definitions/reports/B_BROKEN.yaml", DEFINITION.replace("SALES_QTR", "B_BROKEN").replace("owner: finance", "owner:"));
        assertEquals(3, run("--CHECK_CONFIG=true"));
        for (String message : List.of("nonsense", "owner is missing", "SALES_QTR: OK", "Reports checked: 3, with problems: 2")) {
            assertTrue(console.getOut().contains(message), message + " not in " + console.getOut());
        }
        for (String id : List.of("A_BROKEN", "B_BROKEN", "SALES_QTR")) {
            assertTrue(log().stream().anyMatch(line -> line.at("/report/id").asString().equals(id)
                    && line.at("/message").asString().startsWith(id + ":")), id);
        }
    }

    @Test
    void oneReportCanBeCheckedAlone() throws Exception {
        write("definitions/reports/BROKEN.yaml", "nonsense");
        assertEquals(0, run("--CHECK_CONFIG=true", "--REPORT_ID=SALES_QTR"));
        assertEquals(3, run("--CHECK_CONFIG=true", "--REPORT_ID=BROKEN"));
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
        write("definitions/reports/SALES_QTR.yaml", changed);
        assertEquals(3, run("--CHECK_CONFIG=true"));
        assertTrue(console.getOut().contains(message), console.getOut());
    }

    @Test
    void findsAnUnknownNameInTheTemplate(CapturedOutput console) throws Exception {
        // The template still says {{REGION}}, outside its repeated row. Names inside are only checked by a run with data.
        write("definitions/reports/SALES_QTR.yaml", DEFINITION.replace("REGION", "AREA"));
        write("definitions/sql/sales.sql", QUERY.replace("REGION", "AREA"));
        assertEquals(3, run("--CHECK_CONFIG=true"));
        assertTrue(console.getOut().contains("templates/sales.xlsx could not be filled"), console.getOut());
        assertTrue(console.getOut().contains("REGION"), console.getOut());
    }

    @Test
    void findsAnUnreachableDatabase(CapturedOutput console) throws Exception {
        settings("jdbc:h2:tcp://localhost:1/sales");
        assertEquals(3, run("--CHECK_CONFIG=true"));
        assertTrue(console.getOut().contains("no connection to data source SALES_DB"), console.getOut());
    }

    @Test
    void findsADestinationThatCannotBeUsed(CapturedOutput console) throws Exception {
        Files.writeString(home.resolve("output"), "a file, not a folder");
        assertEquals(3, run("--CHECK_CONFIG=true"));
        assertTrue(console.getOut().contains("SALES_QTR: can't write to destination SALES_REPORTS"), console.getOut());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "--CHECK_CONFIG=yes                        | CHECK_CONFIG must be true or false",
            "--CHECK_CONFIG=true --REPORT_YEAR=2025    | does not use report parameters; remove REPORT_YEAR"})
    void wrongArgumentsGiveExitCode3(String arguments, String message, CapturedOutput console) {
        assertEquals(3, run(arguments.trim().split(" ")));
        assertTrue(console.getOut().contains(message), console.getOut());
    }
}
