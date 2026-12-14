package com.tx.report;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.system.CapturedOutput;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;

import static com.tx.report.run.ExitCode.SUCCESS;
import static com.tx.report.run.ExitCode.INVALID;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Reports in the shared definitions folder, in a folder per vertical, and in folders of any depth, side by side. */
class VerticalsTest extends EngineFixture {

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
        for (String reportId : List.of(SALES_QTR, "CLAIMS_QTR", "SHARED_QTR")) {
            assertExit(SUCCESS, runReport(reportId), reportId);
        }
        assertEquals(List.of("claims_qtr_2025Q4.xlsx", SALES_FILE, "shared_qtr_2025Q4.xlsx"), reports());
        // Claims' own SQL, not the one of finance or the shared folder.
        assertEquals(List.of("Mouse", "20.5"), rows("claims_qtr_2025Q4.xlsx").get(2));
        assertEquals(3, rows("claims_qtr_2025Q4.xlsx").size());

        assertExit(SUCCESS, checkConfig());
        assertOut(console, "Reports checked: 3, no problems");
    }

    @Test
    void aReportIdMayBeUsedOnlyOnce(CapturedOutput console) throws Exception {
        report("claims", "SALES_QTR");
        assertExit(INVALID, runSales());
        assertConsole(console, "The report ID SALES_QTR is used more than once");
        assertExit(INVALID, checkConfig());
        assertNoReport();
    }

    @Test
    void aVerticalCannotUseAnotherVerticalsFiles(CapturedOutput console) throws Exception {
        write("definitions/claims/reports/CLAIMS_QTR.yaml", definition("CLAIMS_QTR")
                .replace("query: ../sql/sales.sql", "query: ../../finance/sql/sales.sql"));
        assertExit(INVALID, runReport("CLAIMS_QTR"));
        assertConsole(console, "'../../finance/sql/sales.sql' must be a file in the folder of claims");
    }

    @Test
    void aVerticalsReportReadsItsOwnFolderOnly(CapturedOutput console) throws Exception {
        Files.delete(home.resolve("definitions/finance/sql/sales.sql"));
        assertExit(INVALID, runSales());
        assertConsole(console, Path.of("finance", "sql", "sales.sql") + " does not exist");
    }

    @Test
    void anUnknownReportSaysWhereItWasLookedFor(CapturedOutput console) throws Exception {
        assertExit(INVALID, runReport("NOTHING"));
        assertConsole(console, "there is no NOTHING.yaml in");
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

        assertExit(SUCCESS, runReport("QS_QTR"));
        assertOut(console, "running finance/quicksolver/QS_QTR/qs.sql");
        assertEquals(3, rows("qs_qtr_2025Q4.xlsx").size());
        assertExit(SUCCESS, runReport("NESTED_QTR"));
        assertOut(console, "running finance/sql/sales.sql");
        assertExit(SUCCESS, checkConfig());
        assertOut(console, "Reports checked: 5, no problems");
    }

    /** A path is relative to the report's own file, so a shared report's path without ../ looks in reports. */
    @Test
    void pathsAreRelativeToTheReportsFile(CapturedOutput console) throws Exception {
        writeReport("SHARED_QTR", definition("SHARED_QTR").replace("query: ../sql/", "query: sql/"));
        assertExit(INVALID, runReport("SHARED_QTR"));
        assertConsole(console, Path.of("reports", "sql", "sales.sql") + " does not exist");
    }

    @Test
    void aSharedReportCannotLeaveTheDefinitionsFolder(CapturedOutput console) throws Exception {
        writeReport("SHARED_QTR", definition("SHARED_QTR")
                .replace("query: ../sql/sales.sql", "query: ../../sales.sql"));
        assertExit(INVALID, runReport("SHARED_QTR"));
        assertConsole(console, "'../../sales.sql' must be a file in the definitions folder");
    }

    /** Hidden folders, such as .git or .idea, are never searched. */
    @Test
    void hiddenFoldersAreSkipped(CapturedOutput console) throws Exception {
        write("definitions/.git/SALES_QTR.yaml", "nonsense");
        write("definitions/finance/.idea/HIDDEN.yaml", "nonsense");
        assertExit(SUCCESS, checkConfig());
        assertOut(console, "Reports checked: 3, no problems");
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
