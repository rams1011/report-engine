package com.tx.report.output;

import com.tx.report.definition.ReportDefinition.Parameter;
import com.tx.report.parameter.ParameterSource;
import com.tx.report.parameter.ParameterType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Map;

import static com.tx.report.parameter.TestParameter.parameter;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FolderPatternTest {

    private static final Map<String, Parameter> PARAMETERS = Map.of(
            "YEAR", parameter("YEAR", ParameterType.INTEGER, ParameterSource.INPUT).build(),
            "STATE", parameter("STATE", ParameterType.STRING, ParameterSource.INPUT).build());

    @Test
    void fillsEachFolder() {
        FolderPattern pattern = new FolderPattern("all7/{YEAR}\\{STATE} x");
        assertEquals(List.of(), pattern.problems(PARAMETERS));
        assertEquals(List.of("all7", "2026", "MA x"), pattern.fill(Map.of("YEAR", 2026, "STATE", "MA")));
        assertEquals(List.of(), new FolderPattern(null).fill(Map.of()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"..", "a/../b", "/a", "a/", "a//b", "C:/a", "\\\\server\\share", "a/...", "a. /b", "{OTHER}"})
    void findsProblems(String pattern) {
        assertFalse(new FolderPattern(pattern).problems(PARAMETERS).isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"..", ".", ". .", "a/b", "..\\x", "C:", " "})
    void aValueCannotLeaveTheDestination(String value) {
        assertThrows(IllegalArgumentException.class, () -> new FolderPattern("{STATE}/x").fill(Map.of("STATE", value)));
    }
}
