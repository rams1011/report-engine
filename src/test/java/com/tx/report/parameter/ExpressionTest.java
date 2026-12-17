package com.tx.report.parameter;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The expressions of derived parameters, such as YTD_END of the All7 YTD report. */
class ExpressionTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '"', value = {
            "yearStart(REPORT_YEAR)                                    | 2026-01-01",
            "yearEnd(REPORT_YEAR)                                      | 2026-12-31",
            "quarterStart(REPORT_YEAR, 4)                              | 2026-10-01",
            "quarterEnd(REPORT_YEAR, 1)                                | 2026-03-31",
            "quarterEnd(REPORT_YEAR, 4)                                | 2026-12-31",
            "monthStart(REPORT_YEAR, REPORT_MONTH)                     | 2026-10-01",
            "monthEnd(REPORT_YEAR, REPORT_MONTH)                       | 2026-10-31",
            "monthEnd(2024, 2)                                         | 2024-02-29",
            "format( monthEnd(REPORT_YEAR,REPORT_MONTH) , 'MM/yyyy')   | 10/2026",
            "REPORT_YEAR                                               | 2026"})
    void calculates(String expression, String expected) {
        assertEquals(expected, Expression.parse(expression).evaluate(Map.of("REPORT_YEAR", 2026, "REPORT_MONTH", 10)).toString());
    }

    @Test
    void knowsItsParametersAndHasNoResultWithoutThem() {
        Expression expression = Expression.parse("monthEnd(REPORT_YEAR, REPORT_MONTH)");
        assertEquals(Set.of("REPORT_YEAR", "REPORT_MONTH"), expression.parameters());
        Map<String, Object> values = new HashMap<>(Map.of("REPORT_YEAR", 2026));
        values.put("REPORT_MONTH", null);
        assertNull(expression.evaluate(values));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "(", "yearStart(", "yearStart(REPORT_YEAR", "yearStart(REPORT_YEAR))", "yearStart(REPORT_YEAR) REPORT_YEAR", "yearStart(REPORT_YEAR,)",
            "yearStart()", "REPORT_YEAR + 1", "monthEnd(REPORT_YEAR)", "nothing(REPORT_YEAR)", "T(java.lang.Runtime).getRuntime()"})
    void rejectsAnythingElse(String expression) {
        assertThrows(IllegalArgumentException.class, () -> Expression.parse(expression));
    }

    @Test
    void explainsValuesThatDoNotFit() {
        String message = assertThrows(IllegalArgumentException.class,
                () -> Expression.parse("quarterStart(REPORT_YEAR, 5)").evaluate(Map.of("REPORT_YEAR", 2026))).getMessage();
        assertTrue(message.contains("quarter must be 1 to 4"), message);
        assertThrows(IllegalArgumentException.class, () -> Expression.parse("monthEnd(REPORT_YEAR, 13)").evaluate(Map.of("REPORT_YEAR", 2026)));
        assertThrows(IllegalArgumentException.class, () -> Expression.parse("yearEnd('x')").evaluate(Map.of()));
    }
}
