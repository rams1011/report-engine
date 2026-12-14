package com.tx.report;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.system.CapturedOutput;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Reports in the shared definitions folder, in a folder per vertical, and in folders of any depth, side by side. */
class VerticalsTest extends EngineFixture {

    private static final String[] RUN = {"--REPORT_YEAR=2025", "--REPORT_QUARTER=4"};

    /** The fixture's report moves to finance; claims gets its own, and one stays shared. */
    @BeforeEach
    void verticals() throws IOException {
        for (String name : List.of("reports/SALES_QTR.yaml", "sql/sales.sql", "templates/sales.xlsx")) {
            Path to = home.resolve("definitions/finance").resolve(name);
            Files.createDirectories(to.getParent());
            Files.copy(home.resolve("definitions").resolve(name), to);
        }
        Files.delete(home.resolve("definitions/reports/SALES_QTR.yaml"));
        report("claims", "CLAIMS_QTR");
        report("", "SHARED_QTR");
    }

    @Test
    void eachReportIsFoundWhereverItIs(CapturedOutput console) throws Exception {
        for (String reportId : List.of("SALES_QTR", "CLAIMS_QTR", "SHARED_QTR")) {
            assertEquals(0, run("--REPORT_ID=" + reportId, RUN[0], RUN[1]), reportId);
        }
        assertEquals(List.of("claims_qtr_2025Q4.xlsx", "sales_2025Q4.xlsx", "shared_qtr_2025Q4.xlsx"), files("output"));
        // Claims' own SQL, not the one of finance or the shared folder.
        assertEquals(List.of("Mouse", "20.5"), rows("claims_qtr_2025Q4.xlsx").get(2));
        assertEquals(3, rows("claims_qtr_2025Q4.xlsx").size());

        assertEquals(0, run("--CHECK_CONFIG=true"));
        assertTrue(console.getOut().contains("Reports checked: 3, no problems"), console.getOut());
    }

    @Test
    void aReportIdMayBeUsedOnlyOnce(CapturedOutput console) throws Exception {
        report("claims", "SALES_QTR");
        assertEquals(3, run("--REPORT_ID=SALES_QTR", RUN[0], RUN[1]));
        assertTrue(console.getAll().contains("The report ID SALES_QTR is used more than once"), console.getAll());
        assertEquals(3, run("--CHECK_CONFIG=true"));
        assertEquals(List.of(), files("output"));
    }

    @Test
    void aVerticalCannotUseAnotherVerticalsFiles(CapturedOutput console) throws Exception {
        write("definitions/claims/reports/CLAIMS_QTR.yaml", definition("CLAIMS_QTR")
                .replace("query: ../sql/sales.sql", "query: ../../finance/sql/sales.sql"));
        assertEquals(3, run("--REPORT_ID=CLAIMS_QTR", RUN[0], RUN[1]));
        assertTrue(console.getAll().contains("'../../finance/sql/sales.sql' must be a file in the folder of claims"),
                console.getAll());
    }

    @Test
    void aVerticalsReportReadsItsOwnFolderOnly(CapturedOutput console) throws Exception {
        Files.delete(home.resolve("definitions/finance/sql/sales.sql"));
        assertEquals(3, run("--REPORT_ID=SALES_QTR", RUN[0], RUN[1]));
        assertTrue(console.getAll().contains(Path.of("finance", "sql", "sales.sql") + " does not exist"), console.getAll());
    }

    @Test
    void anUnknownReportSaysWhereItWasLookedFor(CapturedOutput console) throws Exception {
        assertEquals(3, run("--REPORT_ID=NOTHING", RUN[0], RUN[1]));
        assertTrue(console.getAll().contains("there is no NOTHING.yaml in"), console.getAll());
    }

    /** A folder per report, with its SQL and template next to it, and folders nested inside a vertical. */
    @Test
    void aReportCanSitInAnyFolderWithItsFilesNextToIt(CapturedOutput console) throws Exception {
        String own = "definitions/finance/quicksolver/QS_QTR/";
        write(own + "QS_QTR.yaml", definition("QS_QTR")
                .replace("query: ../sql/sales.sql", "query: qs.sql")
                .replace("template: ../templates/sales.xlsx", "template: qs.xlsx"));
        write(own + "qs.sql", QUERY.replace("ORDER", "AND item = 'Mouse' ORDER"));
        Files.copy(home.resolve("definitions/finance/templates/sales.xlsx"), home.resolve(own + "qs.xlsx"));
        String nested = "definitions/finance/quicksolver/reports/";
        write(nested + "NESTED_QTR.yaml", definition("NESTED_QTR")
                .replace("query: ../sql/sales.sql", "query: ../../sql/sales.sql")
                .replace("template: ../templates/sales.xlsx", "template: ../../templates/sales.xlsx"));

        assertEquals(0, run("--REPORT_ID=QS_QTR", RUN[0], RUN[1]));
        assertTrue(console.getOut().contains("running finance/quicksolver/QS_QTR/qs.sql"), console.getOut());
        assertEquals(3, rows("qs_qtr_2025Q4.xlsx").size());
        assertEquals(0, run("--REPORT_ID=NESTED_QTR", RUN[0], RUN[1]));
        assertTrue(console.getOut().contains("running finance/sql/sales.sql"), console.getOut());
        assertEquals(0, run("--CHECK_CONFIG=true"));
        assertTrue(console.getOut().contains("Reports checked: 5, no problems"), console.getOut());
    }

    /** A path is relative to the report's own file, so a shared report's path without ../ looks in reports. */
    @Test
    void pathsAreRelativeToTheReportsFile(CapturedOutput console) throws Exception {
        write("definitions/reports/SHARED_QTR.yaml", definition("SHARED_QTR").replace("query: ../sql/", "query: sql/"));
        assertEquals(3, run("--REPORT_ID=SHARED_QTR", RUN[0], RUN[1]));
        assertTrue(console.getAll().contains(Path.of("reports", "sql", "sales.sql") + " does not exist"), console.getAll());
    }

    @Test
    void aSharedReportCannotLeaveTheDefinitionsFolder(CapturedOutput console) throws Exception {
        write("definitions/reports/SHARED_QTR.yaml", definition("SHARED_QTR")
                .replace("query: ../sql/sales.sql", "query: ../../sales.sql"));
        assertEquals(3, run("--REPORT_ID=SHARED_QTR", RUN[0], RUN[1]));
        assertTrue(console.getAll().contains("'../../sales.sql' must be a file in the definitions folder"), console.getAll());
    }

    /** Hidden folders, such as .git or .idea, are never searched. */
    @Test
    void hiddenFoldersAreSkipped(CapturedOutput console) throws Exception {
        write("definitions/.git/SALES_QTR.yaml", "nonsense");
        write("definitions/finance/.idea/HIDDEN.yaml", "nonsense");
        assertEquals(0, run("--CHECK_CONFIG=true"));
        assertTrue(console.getOut().contains("Reports checked: 3, no problems"), console.getOut());
    }

    /** A copy of the fixture's report with its own ID, file name and SQL; claims' SQL finds only the mouse. */
    private void report(String vertical, String reportId) throws IOException {
        String folder = vertical.isEmpty() ? "definitions/" : "definitions/" + vertical + "/";
        write(folder + "reports/" + reportId + ".yaml", definition(reportId));
        if (!vertical.isEmpty()) {
            write(folder + "sql/sales.sql", vertical.equals("claims") ? QUERY.replace("ORDER", "AND item = 'Mouse' ORDER") : QUERY);
            Files.createDirectories(home.resolve(folder + "templates"));
            Files.copy(home.resolve("definitions/finance/templates/sales.xlsx"), home.resolve(folder + "templates/sales.xlsx"),
                    StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String definition(String reportId) {
        return DEFINITION.replace("reportId: SALES_QTR", "reportId: " + reportId)
                .replace("fileName: \"sales_", "fileName: \"" + reportId.toLowerCase() + "_");
    }
}
