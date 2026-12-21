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

/** An API's JSON answer as rows, with the fields of the All7 YTD report's premiums, surcharges and totals. */
class JsonRowsTest {

    @Test
    void numbersAreExact() {
        Map<String, Object> row = rows("{\"WRITTEN_PREMIUM\": 0.1, \"STANDARD_PREMIUM\": 12345678901234567890, \"COMPANIES\": 7,"
                + " \"DIA_RATE\": 1.50, \"SURCHARGE_AMT\": -2e3}", null, List.of()).get(0);
        assertEquals(new BigDecimal("0.1"), row.get("WRITTEN_PREMIUM"));
        assertEquals(new BigInteger("12345678901234567890"), row.get("STANDARD_PREMIUM"));
        assertEquals(7L, row.get("COMPANIES"));
        assertEquals(new BigDecimal("1.50"), row.get("DIA_RATE"));
        assertInstanceOf(BigDecimal.class, row.get("SURCHARGE_AMT"));
    }

    @Test
    void textBooleansNullsAndNestedValues() {
        Map<String, Object> row = rows("{\"COMPANY_CD\": \"01\", \"SNAPSHOT\": false, \"SURCHARGE_TEXT\": null,"
                + " \"dwp\": {\"DIA_RATE\": \"2.36\"}, \"COMPANIES\": [1, \"02\"]}", null, List.of()).get(0);
        assertEquals("01", row.get("COMPANY_CD"));
        assertEquals(false, row.get("SNAPSHOT"));
        assertEquals(null, row.get("SURCHARGE_TEXT"));
        assertEquals(Map.of("DIA_RATE", "2.36"), row.get("dwp"));
        assertEquals(List.of(1L, "02"), row.get("COMPANIES"));
        assertEquals(List.of("COMPANY_CD", "SNAPSHOT", "SURCHARGE_TEXT", "dwp", "COMPANIES"), List.copyOf(row.keySet()),
                "in the answer's order");
    }

    @Test
    void theRowsPathIgnoresCase() {
        assertEquals(2, rows("{\"Data\": {\"Items\": [{}, {}]}}", "data.items", List.of()).size());
    }

    @Test
    void datesAreReadFromText() {
        Map<String, Object> row = rows("{\"PREMIUM_MONTH\": \"2026-10-01\", \"RUN_TIMESTAMP\": \"2026-10-31 14:30:00\","
                + " \"SURCHARGE_MONTH\": \"2026-10-31T14:30:00-05:00\", \"YTD_START\": null, \"YTD_THROUGH\": \"2026-10-31\"}",
                null, List.of("premium_month", "RUN_TIMESTAMP", "SURCHARGE_MONTH", "YTD_START")).get(0);
        assertEquals(LocalDate.of(2026, 10, 1), row.get("PREMIUM_MONTH"));
        assertEquals(LocalDateTime.of(2026, 10, 31, 14, 30), row.get("RUN_TIMESTAMP"));
        assertInstanceOf(OffsetDateTime.class, row.get("SURCHARGE_MONTH"));
        assertEquals(null, row.get("YTD_START"));
        assertEquals("2026-10-31", row.get("YTD_THROUGH"), "only the fields named");
    }

    @Test
    void aDateFieldMayNameThePatternTheApiUses() {
        List<Map<String, Object>> rows = rows("[{\"PREMIUM_MONTH\": \"31/10/2026\", \"RUN_TIMESTAMP\": \"10/31/2026 02:30 PM\"}]",
                null, List.of("premium_month:dd/MM/yyyy", "RUN_TIMESTAMP:MM/dd/yyyy hh:mm a"));
        assertEquals(LocalDate.of(2026, 10, 31), rows.get(0).get("PREMIUM_MONTH"));
        assertEquals(LocalDateTime.of(2026, 10, 31, 14, 30), rows.get(0).get("RUN_TIMESTAMP"));

        IllegalArgumentException wrong = assertThrows(IllegalArgumentException.class, () -> rows(
                "[{\"PREMIUM_MONTH\": \"31/10/2026\"}, {\"PREMIUM_MONTH\": \"2026-11-30\"}]", null, List.of("PREMIUM_MONTH:dd/MM/yyyy")));
        assertEquals("row 2: PREMIUM_MONTH is '2026-11-30', not a date in the pattern dd/MM/yyyy (dates: PREMIUM_MONTH:dd/MM/yyyy)",
                wrong.getMessage());
    }

    @Test
    void aFieldOtherRowsHaveIsNull() {
        List<Map<String, Object>> rows = rows("[{\"WRITTEN_PREMIUM\": 1, \"PREMIUM_MONTH\": \"2026-10-01\"},"
                + " {\"written_premium\": 3}, {\"SURCHARGE_AMT\": 4}]", null, List.of("PREMIUM_MONTH"));
        List<String> fields = List.of("WRITTEN_PREMIUM", "PREMIUM_MONTH", "SURCHARGE_AMT");
        assertEquals(Arrays.asList(1L, LocalDate.of(2026, 10, 1), null), values(rows.get(0), fields));
        assertEquals(Arrays.asList(3L, null, null), values(rows.get(1), List.of("written_premium", "PREMIUM_MONTH", "SURCHARGE_AMT")));
        assertEquals(List.of("written_premium", "PREMIUM_MONTH", "SURCHARGE_AMT"), List.copyOf(rows.get(1).keySet()),
                "no second WRITTEN_PREMIUM in other case");
        assertEquals(Arrays.asList(null, null, 4L), values(rows.get(2), fields));
    }

    @Test
    void nestedObjectsAndListItemsAreFilledFieldByField() {
        Map<String, Object> answer = rows("""
                {"companies": [
                  {"dwp": {"WRITTEN_PREMIUM": 150000.50, "DIA_RATE": "2.36"},
                   "surcharges": [{"CO_CODE": "01", "SURCHARGE_AMT": 1011}, {"CO_CODE": "02"}]},
                  {"dwp": {}, "surcharges": [{"SURCHARGE_AMT": 595, "SURCHARGE_TEXT": "Audit surcharge"}]},
                  {"dwp": null}
                ]}""", null, List.of()).get(0);
        List<Map<String, Object>> companies = list(answer.get("companies"));
        List<String> surcharge = List.of("CO_CODE", "SURCHARGE_AMT", "SURCHARGE_TEXT");
        assertEquals(Arrays.asList(null, null), values(map(companies.get(1).get("dwp")), List.of("WRITTEN_PREMIUM", "DIA_RATE")));
        assertEquals(null, companies.get(2).get("dwp"), "a null object stays null");
        assertEquals(null, companies.get(2).get("surcharges"));
        assertEquals(Arrays.asList("02", null, null), values(list(companies.get(0).get("surcharges")).get(1), surcharge));
        assertEquals(Arrays.asList(null, 595L, "Audit surcharge"), values(list(companies.get(1).get("surcharges")).get(0), surcharge));
    }

    @Test
    void aFieldNoRowHasStaysMissing() {
        assertEquals(false, rows("[{\"COMPANY_CD\": \"01\"}, {\"COMPANY_CD\": \"02\"}]", null, List.of()).get(1)
                .containsKey("WRITTEN_PREMIUM"));
    }

    @Test
    void theWholeAnswerMayBeNullOrAList() {
        assertEquals(List.of(), rows("null", null, List.of()));
        assertEquals(List.of(Map.of("COMPANY_CD", "01"), Map.of("COMPANY_CD", "02")),
                rows("[{\"COMPANY_CD\": \"01\"}, {\"COMPANY_CD\": \"02\"}]", null, List.of()));
    }

    @Test
    void whatCantBeUsedIsNamed() {
        assertTrue(problem("x", null).startsWith("the answer is not JSON: Unrecognized token 'x'"), problem("x", null));
        assertEquals("the answer is empty, not JSON", problem("", null));
        assertEquals("the answer has no data.items (rows: data.items.list)", problem("{\"data\": {}}", "data.items.list"));
        assertEquals("the answer is number, not a list of objects or one object", problem("5", null));
        assertEquals("item 2 of the answer is array, not an object", problem("[{}, []]", null));
    }

    /** Reads the rows of a JSON answer. */
    private static List<Map<String, Object>> rows(String json, String path, List<String> dates) {
        return JsonRows.read(json.getBytes(StandardCharsets.UTF_8), path, dates);
    }

    /** Returns a row's values for the names, asserting that each is in the row. */
    private static List<Object> values(Map<String, Object> row, List<String> names) {
        List<Object> values = new ArrayList<>();
        for (String name : names) {
            assertTrue(row.containsKey(name), name + " is not in " + row);
            values.add(row.get(name));
        }
        return values;
    }

    /** Returns a nested object. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return (Map<String, Object>) value;
    }

    /** Returns a nested list of objects. */
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Object value) {
        return (List<Map<String, Object>>) value;
    }

    /** Returns the message of reading an answer that is not valid. */
    private static String problem(String json, String path) {
        return assertThrows(IllegalArgumentException.class, () -> rows(json, path, List.of())).getMessage();
    }
}
