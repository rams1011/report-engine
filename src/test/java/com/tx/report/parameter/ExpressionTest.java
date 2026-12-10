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

class ExpressionTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '"', value = {
            "yearStart(Y)                        | 2024-01-01",
            "yearEnd(Y)                          | 2024-12-31",
            "quarterStart(Y, 4)                  | 2024-10-01",
            "quarterEnd(Y, 1)                    | 2024-03-31",
            "quarterEnd(Y, 4)                    | 2024-12-31",
            "monthStart(Y, M)                    | 2024-02-01",
            "monthEnd(Y, M)                      | 2024-02-29",
            "format( monthEnd(Y,M) , 'MM/yyyy')  | 02/2024",
            "Y                                   | 2024"})
    void calculates(String expression, String expected) {
        assertEquals(expected, Expression.parse(expression).evaluate(Map.of("Y", 2024, "M", 2)).toString());
    }

    @Test
    void knowsItsParametersAndHasNoResultWithoutThem() {
        Expression expression = Expression.parse("monthEnd(Y, M)");
        assertEquals(Set.of("Y", "M"), expression.parameters());
        Map<String, Object> values = new HashMap<>(Map.of("Y", 2024));
        values.put("M", null);
        assertNull(expression.evaluate(values));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "(", "yearStart(", "yearStart(Y", "yearStart(Y))", "yearStart(Y) Y", "yearStart(Y,)",
            "yearStart()", "Y + 1", "monthEnd(Y)", "nothing(Y)", "T(java.lang.Runtime).getRuntime()"})
    void rejectsAnythingElse(String expression) {
        assertThrows(IllegalArgumentException.class, () -> Expression.parse(expression));
    }

    @Test
    void explainsValuesThatDoNotFit() {
        String message = assertThrows(IllegalArgumentException.class,
                () -> Expression.parse("quarterStart(Y, 5)").evaluate(Map.of("Y", 2024))).getMessage();
        assertTrue(message.contains("quarter must be 1 to 4"), message);
        assertThrows(IllegalArgumentException.class, () -> Expression.parse("monthEnd(Y, 13)").evaluate(Map.of("Y", 2024)));
        assertThrows(IllegalArgumentException.class, () -> Expression.parse("yearEnd('x')").evaluate(Map.of()));
    }
}
