package com.tx.report.parameter;

import com.tx.report.EngineSettings;
import com.tx.report.definition.ReportDefinition;
import com.tx.report.definition.ReportDefinition.Parameter;
import com.tx.report.run.ExitCode;
import com.tx.report.run.ReportException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static com.tx.report.parameter.TestParameter.parameter;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ParameterResolverTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 1, 2, 3, 4, 5);

    @Test
    void convertsEveryType() {
        Map<String, Object> values = resolve(Map.of("S", "007", "I", "7", "L", "9876543210", "D", "1.50", "B", "TRUE",
                        "DAY", "20261031", "AT", "2026-10-31T14:30:00"),
                input("S", ParameterType.STRING), input("I", ParameterType.INTEGER), input("L", ParameterType.LONG),
                input("D", ParameterType.BIG_DECIMAL), input("B", ParameterType.BOOLEAN),
                input("DAY", ParameterType.LOCAL_DATE), input("AT", ParameterType.LOCAL_DATE_TIME));
        assertEquals(Map.of("REPORT_ID", "R", "S", "007", "I", 7, "L", 9876543210L, "D", new BigDecimal("1.50"), "B", true,
                "DAY", LocalDate.of(2026, 10, 31), "AT", LocalDateTime.of(2026, 10, 31, 14, 30)), values);
    }

    @Test
    void usesEverySource() {
        Map<String, Object> values = resolve(Map.of("YEAR", "2025"), input("YEAR", ParameterType.INTEGER),
                parameter("PERIL", ParameterType.INTEGER, ParameterSource.FIXED).value("13").build(),
                parameter("RUN_TIMESTAMP", ParameterType.LOCAL_DATE_TIME, ParameterSource.SYSTEM).build(),
                derived("START", ParameterType.LOCAL_DATE, "yearStart(YEAR)"));
        assertEquals(Map.of("REPORT_ID", "R", "YEAR", 2025, "PERIL", 13, "RUN_TIMESTAMP", NOW, "START", LocalDate.of(2025, 1, 1)), values);
    }

    @Test
    void emptyValueCountsAsMissing() {
        Parameter withDefault = parameter("A", ParameterType.INTEGER, ParameterSource.INPUT).defaultValue("5").build();
        assertEquals(5, resolve(Map.of("A", ""), withDefault).get("A"));
        assertNull(resolve(Map.of("A", ""), input("A", ParameterType.INTEGER)).get("A"));
    }

    @Test
    void reportsAllProblemsTogether() {
        Parameter year = parameter("YEAR", ParameterType.INTEGER, ParameterSource.INPUT).required().build();
        Parameter quarter = parameter("QUARTER", ParameterType.INTEGER, ParameterSource.INPUT).required()
                .range(1, 4).build();
        ReportException failure = assertThrows(ReportException.class, () -> resolve(
                Map.of("QUARTER", "5", "DAY", "31.10.2026", "YAER", "2025"),
                year, quarter, input("DAY", ParameterType.LOCAL_DATE), derived("TEXT", ParameterType.STRING, "yearStart(2025)")));
        assertEquals(ExitCode.INVALID, failure.exitCode());
        for (String expected : List.of("YAER is not an input parameter", "YEAR: is required", "QUARTER: 5 is above the maximum of 4",
                "DAY: '31.10.2026' is not a date", "TEXT: yearStart(2025) does not give a String")) {
            assertTrue(failure.getMessage().contains(expected), expected + " not in " + failure.getMessage());
        }
    }

    @Test
    void controlMCannotChangeAFixedValue() {
        Parameter peril = parameter("PERIL", ParameterType.INTEGER, ParameterSource.FIXED).value("13").build();
        assertThrows(ReportException.class, () -> resolve(Map.of("PERIL", "14"), peril));
    }

    @Test
    void aListIsWrittenWithCommas() {
        Parameter states = parameter("STATES", ParameterType.STRING, ParameterSource.INPUT).multiple().pattern("[A-Z]{2}").build();
        Map<String, Object> values = resolve(Map.of("STATES", "MA, NH"), states, derived("TEXT", ParameterType.STRING, "join(STATES, ' + ')"));
        assertEquals(Map.of("REPORT_ID", "R", "STATES", List.of("MA", "NH"), "TEXT", "MA + NH"), values);
        assertProblem("has an empty value", () -> resolve(Map.of("STATES", "MA,,NH"), states));
        assertProblem("'Nh' does not match the pattern", () -> resolve(Map.of("STATES", "MA,Nh"), states));
        assertProblem("at most 2000", () -> resolve(Map.of("STATES", "MA" + ",MA".repeat(2000)), states));
    }

    @Test
    void onlyAllowedValuesAreAccepted() {
        Parameter rate = parameter("RATE", ParameterType.BIG_DECIMAL, ParameterSource.INPUT).allowed("1.5", "2").build();
        assertEquals(new BigDecimal("1.50"), resolve(Map.of("RATE", "1.50"), rate).get("RATE"));
        assertProblem("RATE: '3' is not one of 1.5, 2", () -> resolve(Map.of("RATE", "3"), rate));
    }

    @Test
    void aFixedValueCanBeOverriddenOnlyIfItSaysSo() {
        Parameter peril = parameter("PERIL", ParameterType.INTEGER, ParameterSource.FIXED).value("13").overridable().build();
        assertEquals(14, resolve(Map.of("PERIL", "14"), peril).get("PERIL"));
        assertEquals(13, resolve(Map.of("PERIL", ""), peril).get("PERIL"));
    }

    @Test
    void environmentValuesComeFromTheServerOnly() {
        assertEquals(List.of("MA", "NH"), resolve(Map.of(),
                parameter("REGION", ParameterType.STRING, ParameterSource.ENVIRONMENT).multiple().build()).get("REGION"));
        assertProblem("report.parameters.OTHER is not in this server's settings",
                () -> resolve(Map.of(), parameter("OTHER", ParameterType.STRING, ParameterSource.ENVIRONMENT).build()));
        assertProblem("BAD: 'x' is not a whole number",
                () -> resolve(Map.of(), parameter("BAD", ParameterType.INTEGER, ParameterSource.ENVIRONMENT).build()));
        assertProblem("REGION is not an input parameter", () -> resolve(Map.of("REGION", "VT"),
                parameter("REGION", ParameterType.STRING, ParameterSource.ENVIRONMENT).build()));
    }

    @Test
    void aLookupIsConvertedWithoutChangingItsValue() {
        assertEquals(10, lookup(ParameterType.INTEGER, new BigDecimal("10.00")));
        assertEquals(10L, lookup(ParameterType.LONG, 10));
        assertEquals("10", lookup(ParameterType.STRING, 10));
        assertEquals(7, lookup(ParameterType.INTEGER, "7 "));
        assertEquals(LocalDate.of(2026, 10, 31), lookup(ParameterType.LOCAL_DATE, Date.valueOf("2026-10-31")));
        assertEquals(LocalDate.of(2026, 10, 31), lookup(ParameterType.LOCAL_DATE, Timestamp.valueOf("2026-10-31 00:00:00")));
        assertEquals(NOW, lookup(ParameterType.LOCAL_DATE_TIME, Timestamp.valueOf(NOW)));
        assertProblem("'12.5' is not a whole number", () -> lookup(ParameterType.INTEGER, new BigDecimal("12.5")));
        assertProblem("is not a date", () -> lookup(ParameterType.LOCAL_DATE, Timestamp.valueOf(NOW)));
        assertProblem("is not true or false", () -> lookup(ParameterType.BOOLEAN, 1));
    }

    @Test
    void noLookupRunsWhileAnInputIsWrong() {
        Parameter month = parameter("MONTH", ParameterType.INTEGER, ParameterSource.LOOKUP).query("q.sql").build();
        // The wrong input comes after the lookup; the lookup of this test fails if it is asked for a value.
        assertProblem("YEAR: 'x' is not a whole number", () -> resolve(Map.of("YEAR", "x"), month, input("YEAR", ParameterType.INTEGER)));
    }

    private static Object lookup(ParameterType type, Object found) {
        return resolve(Map.of(), found, parameter("L", type, ParameterSource.LOOKUP).query("q.sql").build()).get("L");
    }

    private static void assertProblem(String expected, Executable action) {
        String message = assertThrows(ReportException.class, action).getMessage();
        assertTrue(message.contains(expected), expected + " not in " + message);
    }

    private static Parameter input(String name, ParameterType type) {
        return parameter(name, type, ParameterSource.INPUT).build();
    }

    private static Parameter derived(String name, ParameterType type, String expression) {
        return parameter(name, type, ParameterSource.DERIVED).expression(expression).build();
    }

    private static Map<String, Object> resolve(Map<String, String> inputs, Parameter... parameters) {
        return resolve(inputs, null, parameters);
    }

    /** @param found what a lookup query finds; {@code null} if none may run */
    private static Map<String, Object> resolve(Map<String, String> inputs, Object found, Parameter... parameters) {
        EngineSettings settings = new EngineSettings("test", null, Map.of(), Map.of(), Map.of("REGION", "MA,NH", "BAD", "x"));
        LookupQuery lookups = (report, parameter, earlier) -> {
            assertNotNull(found, "no query may run");
            return new LookupQuery.Row(List.of("VALUE"), List.of(found));
        };
        return new ParameterResolver(settings, lookups).resolve(
                new ReportDefinition("R", "o", "DB", 1, false, List.of(parameters), List.of(), null, null), inputs, NOW);
    }
}
