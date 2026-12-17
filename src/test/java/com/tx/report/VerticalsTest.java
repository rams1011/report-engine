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

/**
 * All7 YTD reports in the shared definitions folder, in a folder per vertical, and in folders of any depth, side by
 * side. Finance has the fixture's report; DIA has its own for company 02, and one stays shared.
 */
class VerticalsTest extends EngineFixture {

    private static final String DIA_REPORT = "QUICKSOLVER_ALL7_DIA";
    private static final String SHARED_REPORT = "QUICKSOLVER_ALL7_SHARED";
    private static final String DIA_FILE = "quicksolver_all7_dia_202610.xlsx";
    /** Only company 02's premium, then every surcharge. */
    private static final List<String> COMPANY_02 = premium("02", "$80,000.00", "2.38");

    /** The fixture's report moves to finance; DIA gets its own, and one stays shared. */
    @BeforeEach
    void verticals() throws IOException {
        for (String name : List.of("reports/" + ALL7_YTD + ".yaml", "sql/all7-dwp.sql", "sql/all7-surcharge.sql",
                "templates/" + TEMPLATE)) {
            Path to = home.resolve("definitions/finance").resolve(name);
            Files.createDirectories(to.getParent());
            Files.copy(home.resolve("definitions").resolve(name), to);
        }
        Files.delete(home.resolve("definitions/reports/" + ALL7_YTD + ".yaml"));
        report("dia", DIA_REPORT);
        report("", SHARED_REPORT);
    }

    @Test
    void eachReportIsFoundWhereverItIs(CapturedOutput console) throws Exception {
        for (String reportId : List.of(ALL7_YTD, DIA_REPORT, SHARED_REPORT)) {
            assertExit(SUCCESS, runReport(reportId), reportId);
        }
        assertEquals(List.of(DIA_FILE, "quicksolver_all7_shared_202610.xlsx", ALL7_FILE), reports());
        // DIA's own SQL, not the one of finance or the shared folder.
        assertEquals(COMPANY_02, dataRows(DIA_FILE).get(0));
        assertEquals(3, dataRows(DIA_FILE).size());
        assertEquals(4, dataRows(ALL7_FILE).size());

        assertExit(SUCCESS, checkConfig());
        assertOut(console, "Reports checked: 3, no problems");
    }

    @Test
    void aReportIdMayBeUsedOnlyOnce(CapturedOutput console) throws Exception {
        report("dia", ALL7_YTD);
        assertExit(INVALID, runAll7());
        assertConsole(console, "The report ID QUICKSOLVER_ALL7_YTD is used more than once");
        assertExit(INVALID, checkConfig());
        assertNoReport();
    }

    @Test
    void aVerticalCannotUseAnotherVerticalsFiles(CapturedOutput console) throws Exception {
        write("definitions/dia/reports/" + DIA_REPORT + ".yaml", definition(DIA_REPORT)
                .replace("query: ../sql/all7-dwp.sql", "query: ../../finance/sql/all7-dwp.sql"));
        assertExit(INVALID, runReport(DIA_REPORT));
        assertConsole(console, "'../../finance/sql/all7-dwp.sql' must be a file in the folder of dia");
    }

    @Test
    void aVerticalsReportReadsItsOwnFolderOnly(CapturedOutput console) throws Exception {
        Files.delete(home.resolve("definitions/finance/sql/all7-dwp.sql"));
        assertExit(INVALID, runAll7());
        assertConsole(console, Path.of("finance", "sql", "all7-dwp.sql") + " does not exist");
    }

    @Test
    void anUnknownReportSaysWhereItWasLookedFor(CapturedOutput console) throws Exception {
        assertExit(INVALID, runReport("NOTHING"));
        assertConsole(console, "there is no NOTHING.yaml in");
    }

    /** A folder per report, with its SQL and template next to it, and folders nested inside a vertical. */
    @Test
    void aReportCanSitInAnyFolderWithItsFilesNextToIt(CapturedOutput console) throws Exception {
        String own = "definitions/finance/quicksolver/QUICKSOLVER_ALL7_OWN/";
        write(own + "QUICKSOLVER_ALL7_OWN.yaml", definition("QUICKSOLVER_ALL7_OWN")
                .replace("query: ../sql/all7-dwp.sql", "query: dwp.sql")
                .replace("query: ../sql/all7-surcharge.sql", "query: surcharge.sql")
                .replace("template: ../templates/" + TEMPLATE, "template: all7.xlsx"));
        write(own + "dwp.sql", DWP_QUERY.replace("GROUP", "AND company_cd = '02' GROUP"));
        write(own + "surcharge.sql", SURCHARGE_QUERY);
        Files.copy(home.resolve("definitions/finance/templates/" + TEMPLATE), home.resolve(own + "all7.xlsx"));
        String nested = "definitions/finance/quicksolver/reports/";
        write(nested + "QUICKSOLVER_ALL7_NESTED.yaml", definition("QUICKSOLVER_ALL7_NESTED")
                .replace("query: ../sql/", "query: ../../sql/")
                .replace("template: ../templates/", "template: ../../templates/"));

        assertExit(SUCCESS, runReport("QUICKSOLVER_ALL7_OWN"));
        assertOut(console, "running finance/quicksolver/QUICKSOLVER_ALL7_OWN/dwp.sql");
        assertEquals(COMPANY_02, dataRows("quicksolver_all7_own_202610.xlsx").get(0));
        assertExit(SUCCESS, runReport("QUICKSOLVER_ALL7_NESTED"));
        assertOut(console, "running finance/sql/all7-dwp.sql");
        assertExit(SUCCESS, checkConfig());
        assertOut(console, "Reports checked: 5, no problems");
    }

    /** A path is relative to the report's own file, so a shared report's path without ../ looks in reports. */
    @Test
    void pathsAreRelativeToTheReportsFile(CapturedOutput console) throws Exception {
        writeReport(SHARED_REPORT, definition(SHARED_REPORT).replace("query: ../sql/", "query: sql/"));
        assertExit(INVALID, runReport(SHARED_REPORT));
        assertConsole(console, Path.of("reports", "sql", "all7-dwp.sql") + " does not exist");
    }

    @Test
    void aSharedReportCannotLeaveTheDefinitionsFolder(CapturedOutput console) throws Exception {
        writeReport(SHARED_REPORT, definition(SHARED_REPORT)
                .replace("query: ../sql/all7-dwp.sql", "query: ../../all7-dwp.sql"));
        assertExit(INVALID, runReport(SHARED_REPORT));
        assertConsole(console, "'../../all7-dwp.sql' must be a file in the definitions folder");
    }

    /** Hidden folders, such as .git or .idea, are never searched. */
    @Test
    void hiddenFoldersAreSkipped(CapturedOutput console) throws Exception {
        write("definitions/.git/" + ALL7_YTD + ".yaml", "nonsense");
        write("definitions/finance/.idea/HIDDEN.yaml", "nonsense");
        assertExit(SUCCESS, checkConfig());
        assertOut(console, "Reports checked: 3, no problems");
    }

    /** A copy of the fixture's report with its own ID, file name and SQL; DIA's SQL finds only company 02. */
    private void report(String vertical, String reportId) throws IOException {
        String folder = vertical.isEmpty() ? "definitions/" : "definitions/" + vertical + "/";
        write(folder + "reports/" + reportId + ".yaml", definition(reportId));
        if (!vertical.isEmpty()) {
            write(folder + "sql/all7-dwp.sql", vertical.equals("dia") ? DWP_QUERY.replace("GROUP", "AND company_cd = '02' GROUP") : DWP_QUERY);
            write(folder + "sql/all7-surcharge.sql", SURCHARGE_QUERY);
            Files.createDirectories(home.resolve(folder + "templates"));
            Files.copy(home.resolve("definitions/finance/templates/" + TEMPLATE), home.resolve(folder + "templates/" + TEMPLATE),
                    StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String definition(String reportId) {
        return DEFINITION.replace("reportId: " + ALL7_YTD, "reportId: " + reportId)
                .replace("fileName: \"quicksolver_all7_ytd_", "fileName: \"" + reportId.toLowerCase() + "_");
    }
}
