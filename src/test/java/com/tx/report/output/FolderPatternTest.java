package com.tx.report.output;

import com.tx.report.definition.ReportDefinition.Parameter;
import com.tx.report.parameter.ParameterType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Map;

import static com.tx.report.parameter.TestParameter.byName;
import static com.tx.report.parameter.TestParameter.input;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Destination folders such as the All7 YTD report's all7/{REPORT_YEAR}. */
class FolderPatternTest {

    private static final Map<String, Parameter> PARAMETERS = byName(
            input("REPORT_YEAR", ParameterType.INTEGER),
            input("COMPANY_CD", ParameterType.STRING));

    @Test
    void fillsEachFolder() {
        FolderPattern pattern = new FolderPattern("all7/{REPORT_YEAR}\\{COMPANY_CD} ytd");
        assertEquals(List.of(), pattern.problems(PARAMETERS));
        assertEquals(List.of("all7", "2026", "01 ytd"), pattern.fill(Map.of("REPORT_YEAR", 2026, "COMPANY_CD", "01")));
        assertEquals(List.of(), new FolderPattern(null).fill(Map.of()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"..", "a/../b", "/a", "a/", "a//b", "C:/a", "\\\\server\\share", "a/...", "a. /b", "{UNKNOWN}"})
    void findsProblems(String pattern) {
        assertFalse(new FolderPattern(pattern).problems(PARAMETERS).isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"..", ".", ". .", "a/b", "..\\x", "C:", " "})
    void aValueCannotLeaveTheDestination(String value) {
        assertThrows(IllegalArgumentException.class, () -> new FolderPattern("{COMPANY_CD}/x").fill(Map.of("COMPANY_CD", value)));
    }
}
