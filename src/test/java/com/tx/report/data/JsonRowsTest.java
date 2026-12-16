package com.tx.report.data;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** An API's JSON answer as rows. */
class JsonRowsTest {

    @Test
    void numbersAreExact() {
        Map<String, Object> row = rows("{\"A\": 0.1, \"B\": 12345678901234567890, \"C\": 7, \"D\": 1.50, \"E\": -2e3}", null, List.of()).get(0);
        assertEquals(new BigDecimal("0.1"), row.get("A"));
        assertEquals(new BigInteger("12345678901234567890"), row.get("B"));
        assertEquals(7L, row.get("C"));
        assertEquals(new BigDecimal("1.50"), row.get("D"));
        assertInstanceOf(BigDecimal.class, row.get("E"));
    }

    @Test
    void textBooleansNullsAndNestedValues() {
        Map<String, Object> row = rows("{\"T\": \"x\", \"B\": false, \"N\": null, \"O\": {\"name\": \"Acme\"}, \"L\": [1, \"a\"]}",
                null, List.of()).get(0);
        assertEquals("x", row.get("T"));
        assertEquals(false, row.get("B"));
        assertEquals(null, row.get("N"));
        assertEquals(Map.of("name", "Acme"), row.get("O"));
        assertEquals(List.of(1L, "a"), row.get("L"));
        assertEquals(List.of("T", "B", "N", "O", "L"), List.copyOf(row.keySet()), "in the answer's order");
    }

    @Test
    void theRowsPathIgnoresCase() {
        assertEquals(2, rows("{\"Data\": {\"Items\": [{}, {}]}}", "data.items", List.of()).size());
    }

    @Test
    void datesAreReadFromText() {
        Map<String, Object> row = rows("{\"D\": \"2026-10-31\", \"T\": \"2026-10-31 14:30:00\", \"O\": \"2026-10-31T14:30:00+05:30\","
                + " \"E\": null, \"X\": \"2026-10-31\"}", null, List.of("d", "T", "O", "E")).get(0);
        assertEquals(LocalDate.of(2026, 10, 31), row.get("D"));
        assertEquals(LocalDateTime.of(2026, 10, 31, 14, 30), row.get("T"));
        assertInstanceOf(OffsetDateTime.class, row.get("O"));
        assertEquals(null, row.get("E"));
        assertEquals("2026-10-31", row.get("X"), "only the fields named");
    }

    @Test
    void aFieldOtherRowsHaveIsNull() {
        List<Map<String, Object>> rows = rows("[{\"A\": 1, \"B\": \"2026-10-31\"}, {\"a\": 3}, {\"C\": 4}]", null, List.of("B"));
        assertEquals(Arrays.asList(1L, LocalDate.of(2026, 10, 31), null), values(rows.get(0), "A", "B", "C"));
        assertEquals(Arrays.asList(3L, null, null), values(rows.get(1), "a", "B", "C"));
        assertEquals(List.of("a", "B", "C"), List.copyOf(rows.get(1).keySet()), "no second A in other case");
        assertEquals(Arrays.asList(null, null, 4L), values(rows.get(2), "A", "B", "C"));
    }

    @Test
    void nestedObjectsAndListItemsAreFilledFieldByField() {
        Map<String, Object> answer = rows("""
                {"orders": [
                  {"customer": {"name": "Acme", "city": "Boston"}, "lines": [{"SKU": "a", "QTY": 2}, {"SKU": "b"}]},
                  {"customer": {}, "lines": [{"QTY": 1, "NOTE": "rush"}]},
                  {"customer": null}
                ]}""", null, List.of()).get(0);
        List<Map<String, Object>> orders = list(answer.get("orders"));
        assertEquals(Arrays.asList(null, null), values(map(orders.get(1).get("customer")), "name", "city"));
        assertEquals(null, orders.get(2).get("customer"), "a null object stays null");
        assertEquals(null, orders.get(2).get("lines"));
        assertEquals(Arrays.asList("b", null, null), values(list(orders.get(0).get("lines")).get(1), "SKU", "QTY", "NOTE"));
        assertEquals(Arrays.asList(null, 1L, "rush"), values(list(orders.get(1).get("lines")).get(0), "SKU", "QTY", "NOTE"));
    }

    @Test
    void aFieldNoRowHasStaysMissing() {
        assertEquals(false, rows("[{\"A\": 1}, {\"A\": 2}]", null, List.of()).get(1).containsKey("B"));
    }

    @Test
    void theWholeAnswerMayBeNullOrAList() {
        assertEquals(List.of(), rows("null", null, List.of()));
        assertEquals(List.of(Map.of("A", 1L), Map.of("A", 2L)), rows("[{\"A\": 1}, {\"A\": 2}]", null, List.of()));
    }

    @Test
    void whatCantBeUsedIsNamed() {
        assertTrue(problem("x", null).startsWith("the answer is not JSON: Unrecognized token 'x'"), problem("x", null));
        assertEquals("the answer is empty, not JSON", problem("", null));
        assertEquals("the answer has no data.items (rows: data.items.list)", problem("{\"data\": {}}", "data.items.list"));
        assertEquals("the answer is number, not a list of objects or one object", problem("5", null));
        assertEquals("item 2 of the answer is array, not an object", problem("[{}, []]", null));
    }

    private static List<Map<String, Object>> rows(String json, String path, List<String> dates) {
        return JsonRows.read(json.getBytes(StandardCharsets.UTF_8), path, dates);
    }

    private static List<Object> values(Map<String, Object> row, String... names) {
        List<Object> values = new ArrayList<>();
        for (String name : names) {
            assertTrue(row.containsKey(name), name + " is not in " + row);
            values.add(row.get(name));
        }
        return values;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Object value) {
        return (List<Map<String, Object>>) value;
    }

    private static String problem(String json, String path) {
        return assertThrows(IllegalArgumentException.class, () -> rows(json, path, List.of())).getMessage();
    }
}
