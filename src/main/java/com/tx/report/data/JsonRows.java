package com.tx.report.data;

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
import java.util.TreeMap;

/**
 * Turns an API's JSON answer into rows: a list of objects gives one row each, one object gives one row and
 * {@code null} none. Nested objects and lists are kept, and numbers are exact. A field that some rows have and others
 * leave out is {@code null} in the others, at every depth.
 */
final class JsonRows {

    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(JsonNodeFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    private JsonRows() {
    }

    /**
     * Reads an answer's rows.
     *
     * @param body  the answer's bytes
     * @param rows  where the rows are, such as {@code data.items}; {@code null} for the whole answer
     * @param dates fields whose text is read as a date, time or date-time: {@code NAME}, or {@code NAME:pattern}
     * @return the rows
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
        Map<String, DateField> dateFields = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        dates.stream().map(DateField::of).forEach(field -> dateFields.put(field.name(), field));
        List<Map<String, Object>> result = new ArrayList<>();
        if (found.isNull()) {
            return result;
        }
        if (found.isObject()) {
            result.add(row(found, dateFields, 1));
            fillMissing(result); // the items of its lists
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
        fillMissing(result);
        return result;
    }

    /**
     * Gives each object every field that any of them has, as {@code null} where it lacks one, and does the same for
     * the objects nested in them. Names are compared ignoring case.
     *
     * @param objects the objects, changed in place
     */
    @SuppressWarnings("unchecked")
    static void fillMissing(List<Map<String, Object>> objects) {
        Map<String, String> fields = new LinkedHashMap<>();
        for (Map<String, Object> object : objects) {
            object.keySet().forEach(name -> fields.putIfAbsent(name.toLowerCase(Locale.ROOT), name));
        }
        if (fields.isEmpty()) {
            return;
        }
        Map<String, List<Map<String, Object>>> nested = new LinkedHashMap<>();
        for (Map<String, Object> object : objects) {
            Map<String, String> own = new LinkedHashMap<>();
            object.keySet().forEach(name -> own.put(name.toLowerCase(Locale.ROOT), name));
            fields.forEach((lower, name) -> {
                if (!own.containsKey(lower)) {
                    object.put(name, null);
                    return;
                }
                Object value = object.get(own.get(lower));
                List<Map<String, Object>> group = nested.computeIfAbsent(lower, key -> new ArrayList<>());
                if (value instanceof Map<?, ?> map) {
                    group.add((Map<String, Object>) map);
                } else if (value instanceof List<?> list) {
                    list.stream().filter(Map.class::isInstance).forEach(item -> group.add((Map<String, Object>) item));
                }
            });
        }
        nested.values().forEach(JsonRows::fillMissing);
    }

    /** Returns the node at a dotted path in the answer; fails when a part is missing. */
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

    /** Returns the field with a name, matched ignoring case, or {@code null} when there is none. */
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

    /** Converts a JSON object to a row, reading date fields as dates. */
    private static Map<String, Object> row(JsonNode object, Map<String, DateField> dates, int number) {
        Map<String, Object> row = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> entry : object.properties()) {
            Object value = value(entry.getValue());
            DateField date = dates.get(entry.getKey());
            if (date != null && value != null) {
                value = date(entry.getKey(), date, value, number);
            }
            row.put(entry.getKey(), value);
        }
        return row;
    }

    /** Reads a date field's text as a date, time or date-time; fails when it is not one. */
    private static Object date(String name, DateField field, Object value, int number) {
        Object date = value instanceof String text && !text.isBlank() ? field.read(text) : null;
        if (date == null) {
            throw new IllegalArgumentException("row " + number + ": " + name + " is '" + value + "', not "
                    + field.expected() + " (dates: " + field + ")");
        }
        return date;
    }

    /** Converts a JSON value to a Java value: maps, lists, exact numbers, booleans and text. */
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

    /** Returns where the rows are, for messages. */
    private static String where(String rows) {
        return rows == null ? "the answer" : rows;
    }

    /** Returns a JSON value's kind for messages, such as {@code text} or {@code number}. */
    private static String kind(JsonNode node) {
        return node.getNodeType().name().toLowerCase(Locale.ROOT).replace("string", "text");
    }
}
