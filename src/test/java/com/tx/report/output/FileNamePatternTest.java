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

import static com.tx.report.parameter.TestParameter.parameter;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FileNamePatternTest {

    private static final Map<String, Parameter> PARAMETERS = Map.of(
            "MONTH", parameter("MONTH", ParameterType.INTEGER, ParameterSource.INPUT).build(),
            "STATE", parameter("STATE", ParameterType.STRING, ParameterSource.INPUT).build(),
            "STATES", parameter("STATES", ParameterType.STRING, ParameterSource.INPUT).multiple().build(),
            "DAY", parameter("DAY", ParameterType.LOCAL_DATE, ParameterSource.INPUT).build(),
            "AT", parameter("AT", ParameterType.LOCAL_DATE_TIME, ParameterSource.INPUT).build());

    @Test
    void fillsAndFormats() {
        FileNamePattern pattern = new FileNamePattern("r_{STATE}_{MONTH}_{MONTH:00}_{DAY}_{DAY:yyyy-MM}_{AT}_{AT:HHmm}.xlsx");
        assertEquals(List.of(), pattern.problems(PARAMETERS));
        assertEquals("r_MA_7_07_20260731_2026-07_20260801020304_0203.xlsx", pattern.fill(Map.of("STATE", "MA", "MONTH", 7,
                "DAY", LocalDate.of(2026, 7, 31), "AT", LocalDateTime.of(2026, 8, 1, 2, 3, 4))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{OTHER}.xlsx", "{STATES}.xlsx", "a/b.xlsx", "..\\b.xlsx", "{MONTH:#.0}.xlsx", "{STATE:00}.xlsx",
            "{DAY:HH}.xlsx", "{DAY:nonsense}.xlsx", "{MONTH.xlsx"})
    void findsProblems(String pattern) {
        assertFalse(new FileNamePattern(pattern).problems(PARAMETERS).isEmpty());
    }

    @Test
    void aValueCannotChangeTheFolder() {
        FileNamePattern pattern = new FileNamePattern("{STATE}.xlsx");
        assertThrows(IllegalArgumentException.class, () -> pattern.fill(Map.of("STATE", "..\\..\\x")));
        assertThrows(IllegalArgumentException.class, () -> pattern.fill(Map.of()));
    }
}
