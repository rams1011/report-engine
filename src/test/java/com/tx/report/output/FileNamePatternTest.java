package com.tx.report.output;

import com.tx.report.definition.ReportDefinition.Parameter;
import com.tx.report.parameter.ParameterSource;
import com.tx.report.parameter.ParameterType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static com.tx.report.parameter.TestParameter.byName;
import static com.tx.report.parameter.TestParameter.input;
import static com.tx.report.parameter.TestParameter.parameter;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** File names such as the All7 YTD report's, filled from its parameters. */
class FileNamePatternTest {

    private static final Map<String, Parameter> PARAMETERS = byName(
            input("REPORT_MONTH", ParameterType.INTEGER),
            input("COMPANY_CD", ParameterType.STRING),
            parameter("COMPANIES", ParameterType.STRING, ParameterSource.INPUT).multiple().build(),
            input("YTD_END", ParameterType.LOCAL_DATE),
            input("RUN_TIMESTAMP", ParameterType.LOCAL_DATE_TIME));

    @Test
    void fillsAndFormats() {
        FileNamePattern pattern = new FileNamePattern("quicksolver_all7_ytd_{COMPANY_CD}_{REPORT_MONTH}_{REPORT_MONTH:00}_{YTD_END}_{YTD_END:yyyy-MM}_{RUN_TIMESTAMP}_{RUN_TIMESTAMP:HHmm}.xlsx");
        assertEquals(List.of(), pattern.problems(PARAMETERS));
        assertEquals("quicksolver_all7_ytd_01_7_07_20260731_2026-07_20260801020304_0203.xlsx", pattern.fill(Map.of("COMPANY_CD", "01", "REPORT_MONTH", 7,
                "YTD_END", LocalDate.of(2026, 7, 31), "RUN_TIMESTAMP", LocalDateTime.of(2026, 8, 1, 2, 3, 4))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{UNKNOWN}.xlsx", "{COMPANIES}.xlsx", "a/b.xlsx", "..\\b.xlsx", "{REPORT_MONTH:#.0}.xlsx", "{COMPANY_CD:00}.xlsx",
            "{YTD_END:HH}.xlsx", "{YTD_END:nonsense}.xlsx", "{REPORT_MONTH.xlsx"})
    void findsProblems(String pattern) {
        assertFalse(new FileNamePattern(pattern).problems(PARAMETERS).isEmpty());
    }

    @Test
    void aValueCannotChangeTheFolder() {
        FileNamePattern pattern = new FileNamePattern("{COMPANY_CD}.xlsx");
        assertThrows(IllegalArgumentException.class, () -> pattern.fill(Map.of("COMPANY_CD", "..\\..\\x")));
        assertThrows(IllegalArgumentException.class, () -> pattern.fill(Map.of()));
    }
}
