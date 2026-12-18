package com.tx.report.output;

import com.tx.report.definition.ReportDefinition;
import com.tx.report.definition.ReportDefinition.Parameter;
import com.tx.report.parameter.ParameterType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static com.tx.report.parameter.TestParameter.byName;
import static com.tx.report.parameter.TestParameter.input;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Tests complete folders that a definition names itself, such as the All7 YTD report's folder on a share. */
class DestinationFolderTest {

    private static final Map<String, Parameter> NAMES = ReportDefinition.nameParameters(byName(
            input("REPORT_YEAR", ParameterType.INTEGER),
            input("COMPANY_CD", ParameterType.STRING)));
    private static final Map<String, Object> VALUES = Map.of("REPORT_YEAR", 2026, "COMPANY_CD", "01");

    @ParameterizedTest
    @ValueSource(strings = {
            "//fileserver/reports/{REPORT_ENV}/finance/all7/{REPORT_YEAR}",
            "D:/reports/{REPORT_ENV}/all7/{REPORT_YEAR}",
            "D:\\reports\\{REPORT_ENV}\\all7\\{REPORT_YEAR}",
            "D:/reports/uat/all7",
            "D:/{REPORT_ENV}",
            "//reports-{REPORT_ENV}/finance/{REPORT_YEAR}",
            "//fileserver/{REPORT_ENV}/all7"})
    void acceptsACompleteFolder(String folder) {
        assertEquals(List.of(), new DestinationFolder(folder).problems(NAMES));
    }

    @Test
    void fillsTheEnvironmentFirstAndThenTheParameters() {
        DestinationFolder folder = new DestinationFolder("//fileserver/reports/{REPORT_ENV}/all7/{REPORT_YEAR}/{COMPANY_CD}")
                .in("uat");
        assertEquals(Path.of("\\\\fileserver\\reports\\uat\\all7"), folder.root());
        assertEquals(Path.of("\\\\fileserver\\reports\\uat\\all7\\2026\\01"), folder.fill(VALUES));
    }

    @Test
    void aFolderWithoutParametersIsUsedAsItIs() {
        DestinationFolder folder = new DestinationFolder("D:/reports/uat/all7/");
        assertEquals(Path.of("D:\\reports\\uat\\all7"), folder.root());
        assertEquals(Path.of("D:\\reports\\uat\\all7"), folder.fill(Map.of()));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "reports/{REPORT_YEAR}",
            "{REPORT_ENV}/all7",
            "D:{REPORT_YEAR}",
            "//{REPORT_YEAR}/share/all7",
            "//fileserver/{REPORT_YEAR}/all7",
            "D:/reports/{REPORT_ENV:00}",
            "D:/reports/../windows/{REPORT_YEAR}",
            "D:/reports/./{REPORT_YEAR}",
            "D:/reports/{REPORT_YEAR}/../x",
            "D:/reports/{REPORT_YEAR}/",
            "D:/reports/{UNKNOWN}",
            "D:/reports/{REPORT_YEAR:yyyy}"})
    void findsProblems(String folder) {
        assertFalse(new DestinationFolder(folder).problems(NAMES).isEmpty(), folder);
    }

    @ParameterizedTest
    @ValueSource(strings = {"..", "a/b", "C:", ""})
    void aValueCanNotLeaveTheFolder(String company) {
        DestinationFolder folder = new DestinationFolder("D:/reports/{COMPANY_CD}");
        assertThrows(IllegalArgumentException.class, () -> folder.fill(Map.of("COMPANY_CD", company)));
    }
}
