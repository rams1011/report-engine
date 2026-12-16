package com.tx.report.data;

import com.tx.template.data.TemplateDates;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.cfg.JsonNodeFeature;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Turns an API's JSON answer into rows: a list of objects gives one row each, one object gives one row, {@code null}
 * none. Nested objects and lists stay as they are, so a template reads {@code {{customer.name}}} or
 * {@code {{#each lines}}}. Numbers are exact ({@code BigDecimal}, or {@code Long} for whole ones).
 */
final class JsonRows {

    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(JsonNodeFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    private JsonRows() {
    }

    /**
     * @param rows  where the rows are, such as {@code data.items}; {@code null} for the whole answer
     * @param dates fields whose text is read as a date or date and time
     * @throws IllegalArgumentException with what is wrong with the answer
     */
    static List<Map<String, Object>> read(byte[] body, String rows, List<String> dates) {
        JsonNode answer;
        try {
            answer = JSON.readTree(body);
        } catch (JacksonException invalid) {
            throw new IllegalArgumentException("the answer is not JSON: " + invalid.getOriginalMessage());
        }
        if (answer == null || answer.isMissingNode()) {
            throw new IllegalArgumentException("the answer is empty, not JSON");
        }
        JsonNode found = rows == null ? answer : at(answer, rows);
        Set<String> dateFields = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        dateFields.addAll(dates);
        List<Map<String, Object>> result = new ArrayList<>();
        if (found.isNull()) {
            return result;
        }
        if (found.isObject()) {
            result.add(row(found, dateFields, 1));
            return result;
        }
        if (!found.isArray()) {
            throw new IllegalArgumentException(where(rows) + " is " + kind(found) + ", not a list of objects or one object");
        }
        int number = 0;
        for (JsonNode item : found.values()) {
            number++;
            if (!item.isObject()) {
                throw new IllegalArgumentException("item " + number + " of " + where(rows) + " is " + kind(item)
                        + ", not an object");
            }
            result.add(row(item, dateFields, number));
        }
        return result;
    }

    private static JsonNode at(JsonNode answer, String path) {
        JsonNode current = answer;
        StringBuilder walked = new StringBuilder();
        for (String field : path.split("\\.")) {
            walked.append(walked.isEmpty() ? "" : ".").append(field);
            JsonNode next = current.isObject() ? field(current, field) : null;
            if (next == null) {
                throw new IllegalArgumentException("the answer has no " + walked + " (rows: " + path + ")");
            }
            current = next;
        }
        return current;
    }

    /** The field with this name, or with the name in other case; {@code null} if there is none. */
    private static JsonNode field(JsonNode object, String name) {
        JsonNode exact = object.get(name);
        if (exact != null) {
            return exact;
        }
        for (Map.Entry<String, JsonNode> entry : object.properties()) {
            if (entry.getKey().equalsIgnoreCase(name)) {
                return entry.getValue();
            }
        }
        return null;
    }

    private static Map<String, Object> row(JsonNode object, Set<String> dates, int number) {
        Map<String, Object> row = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> entry : object.properties()) {
            Object value = value(entry.getValue());
            if (dates.contains(entry.getKey()) && value != null) {
                value = date(entry.getKey(), value, number);
            }
            row.put(entry.getKey(), value);
        }
        return row;
    }

    private static Object date(String field, Object value, int number) {
        Object date = value instanceof String text && !text.isBlank() ? TemplateDates.parse(text) : null;
        if (date == null) {
            throw new IllegalArgumentException("row " + number + ": " + field + " is '" + value
                    + "', not a date such as 2026-10-31 or 2026-10-31T14:30:00 (dates: " + field + ")");
        }
        return date;
    }

    private static Object value(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isObject()) {
            Map<String, Object> object = new LinkedHashMap<>();
            node.properties().forEach(entry -> object.put(entry.getKey(), value(entry.getValue())));
            return object;
        }
        if (node.isArray()) {
            List<Object> list = new ArrayList<>();
            node.values().forEach(item -> list.add(value(item)));
            return list;
        }
        if (node.isIntegralNumber()) {
            BigInteger whole = node.bigIntegerValue();
            return whole.bitLength() < Long.SIZE ? (Object) whole.longValue() : whole;
        }
        if (node.isNumber()) {
            return node.decimalValue();
        }
        if (node.isBoolean()) {
            return node.booleanValue();
        }
        if (node.isString()) {
            return node.stringValue();
        }
        return node.asString();
    }

    private static String where(String rows) {
        return rows == null ? "the answer" : rows;
    }

    private static String kind(JsonNode node) {
        return node.getNodeType().name().toLowerCase(Locale.ROOT).replace("string", "text");
    }
}
