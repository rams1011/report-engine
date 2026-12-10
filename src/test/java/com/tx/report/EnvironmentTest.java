package com.tx.report;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import tools.jackson.databind.JsonNode;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The same definitions in several environments, each with its own folders. */
class EnvironmentTest extends EngineFixture {

    private static final String[] RUN = {"--REPORT_ID=SALES_QTR", "--REPORT_YEAR=2025", "--REPORT_QUARTER=4"};

    @Test
    void eachEnvironmentHasItsOwnFolderAndEachReportItsOwnPath(CapturedOutput console) throws Exception {
        write("definitions/reports/SALES_QTR.yaml",
                DEFINITION.replace("target: SALES_REPORTS", "target: SALES_REPORTS, path: \"sales/{REPORT_YEAR}\""));
        for (String environment : List.of("one", "two")) {
            environment(environment, "${report.home}/" + environment);
            System.setProperty("report.env", environment.toUpperCase());
            assertEquals(0, run(RUN));
            assertEquals(List.of("sales_2025Q4.xlsx"), files(environment + "/sales/2025"));
            assertTrue(console.getOut().contains("started in environment " + environment), console.getOut());
        }
        assertEquals(List.of(), files("output"));
        for (JsonNode line : log()) {
            assertTrue(line.at("/service/environment").asString().matches("one|two"), line.toString());
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "''     | REPORT_ENV is not set",
            "other  | application-other.yaml does not exist",
            "../uat | may only contain letters",
            "a,b    | may only contain letters"})
    void withoutAValidEnvironmentNothingRuns(String environment, String message, CapturedOutput console) throws Exception {
        System.setProperty("report.env", environment);
        assertEquals(3, run(RUN));
        assertTrue(console.getAll().contains(message), console.getAll());
        assertTrue(log().get(0).at("/message").asString().contains(message), log().toString());
        assertEquals(List.of(), files("output"));
    }

    @Test
    void controlMCannotChooseTheEnvironment(CapturedOutput console) {
        assertEquals(3, run("--REPORT_ID=SALES_QTR", "--REPORT_YEAR=2025", "--REPORT_QUARTER=4", "--REPORT_ENV=prod"));
        assertTrue(console.getOut().contains("REPORT_ENV is not an input parameter"), console.getOut());
    }

    @Test
    void anUnknownDestinationIsFoundBeforeAnyQueryRuns(CapturedOutput console) throws Exception {
        write("definitions/reports/SALES_QTR.yaml", DEFINITION.replace("SALES_REPORTS", "OTHER"));
        assertEquals(3, run(RUN));
        assertTrue(console.getOut().contains("This environment has no destination OTHER"), console.getOut());
        assertFalse(console.getOut().contains("Dataset sales"), console.getOut());
    }

    @ParameterizedTest
    @ValueSource(strings = {"reports/out", ""})
    void aDestinationNeedsACompletePath(String folder, CapturedOutput console) throws Exception {
        environment("test", folder);
        assertEquals(3, run(RUN));
        assertTrue(console.getAll().contains("report.destinations.SALES_REPORTS.folder"), console.getAll());
    }

    @Test
    void aDestinationCanBeAShare() {
        var share = new EngineSettings.Destination("//files/finance/uat");
        new EngineSettings("uat", null, Map.of(), Map.of("FINANCE", share), Map.of());
        assertEquals(Path.of("\\\\files\\finance\\uat"), share.path());
    }

    private void environment(String name, String folder) throws Exception {
        write("config/application-" + name + ".yaml",
                "report:\n  destinations:\n    SALES_REPORTS: { folder: \"" + folder + "\" }\n");
    }
}
