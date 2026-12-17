package com.tx.report.parameter;

import com.tx.report.EngineSettings;
import com.tx.report.TestSettings;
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
import static com.tx.report.parameter.TestParameter.derived;
import static com.tx.report.parameter.TestParameter.input;
import static com.tx.report.parameter.TestParameter.parameter;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Parameters of the All7 YTD report and its kind, resolved from inputs, settings, lookups and expressions. */
class ParameterResolverTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 1, 2, 3, 4, 5);
    private static final String REPORT_ID = "QUICKSOLVER_ALL7_YTD";
    private static final String LOOKUP_FILE = "sql/ytd-start.sql";

    @Test
    void convertsEveryType() {
        Map<String, Object> values = resolve(Map.of("COMPANY_CD", "01", "REPORT_MONTH", "10", "WRITTEN_PREMIUM", "9876543210",
                        "DIA_RATE", "2.36", "SNAPSHOT", "TRUE", "YTD_END", "20261031", "RUN_TIMESTAMP", "2026-10-31T14:30:00"),
                input("COMPANY_CD", ParameterType.STRING), input("REPORT_MONTH", ParameterType.INTEGER),
                input("WRITTEN_PREMIUM", ParameterType.LONG), input("DIA_RATE", ParameterType.BIG_DECIMAL),
                input("SNAPSHOT", ParameterType.BOOLEAN), input("YTD_END", ParameterType.LOCAL_DATE),
                input("RUN_TIMESTAMP", ParameterType.LOCAL_DATE_TIME));
        assertEquals(Map.of(ReportDefinition.REPORT_ID, REPORT_ID, "COMPANY_CD", "01", "REPORT_MONTH", 10, "WRITTEN_PREMIUM", 9876543210L,
                "DIA_RATE", new BigDecimal("2.36"), "SNAPSHOT", true, "YTD_END", LocalDate.of(2026, 10, 31),
                "RUN_TIMESTAMP", LocalDateTime.of(2026, 10, 31, 14, 30)), values);
    }

    @Test
    void usesEverySource() {
        Map<String, Object> values = resolve(Map.of("REPORT_YEAR", "2026"), input("REPORT_YEAR", ParameterType.INTEGER),
                parameter("REPORT_MONTH", ParameterType.INTEGER, ParameterSource.FIXED).value("10").build(),
                parameter("RUN_TIMESTAMP", ParameterType.LOCAL_DATE_TIME, ParameterSource.SYSTEM).build(),
                derived("YTD_START", ParameterType.LOCAL_DATE, "yearStart(REPORT_YEAR)"));
        assertEquals(Map.of(ReportDefinition.REPORT_ID, REPORT_ID, "REPORT_YEAR", 2026, "REPORT_MONTH", 10, "RUN_TIMESTAMP", NOW,
                "YTD_START", LocalDate.of(2026, 1, 1)), values);
    }

    @Test
    void emptyValueCountsAsMissing() {
        Parameter withDefault = parameter("REPORT_MONTH", ParameterType.INTEGER, ParameterSource.INPUT).defaultValue("10").build();
        assertEquals(10, resolve(Map.of("REPORT_MONTH", ""), withDefault).get("REPORT_MONTH"));
        assertNull(resolve(Map.of("REPORT_MONTH", ""), input("REPORT_MONTH", ParameterType.INTEGER)).get("REPORT_MONTH"));
    }

    @Test
    void reportsAllProblemsTogether() {
        Parameter year = parameter("REPORT_YEAR", ParameterType.INTEGER, ParameterSource.INPUT).required().build();
        Parameter month = parameter("REPORT_MONTH", ParameterType.INTEGER, ParameterSource.INPUT).required()
                .range(1, 12).build();
        ReportException failure = assertThrows(ReportException.class, () -> resolve(
                Map.of("REPORT_MONTH", "13", "YTD_END", "31.10.2026", "REPORT_YAER", "2026"),
                year, month, input("YTD_END", ParameterType.LOCAL_DATE), derived("YTD_THROUGH", ParameterType.STRING, "yearStart(2026)")));
        assertEquals(ExitCode.INVALID, failure.exitCode());
        for (String expected : List.of("REPORT_YAER is not an input parameter", "REPORT_YEAR: is required",
                "REPORT_MONTH: 13 is above the maximum of 12", "YTD_END: '31.10.2026' is not a date",
                "YTD_THROUGH: yearStart(2026) does not give a String")) {
            assertTrue(failure.getMessage().contains(expected), expected + " not in " + failure.getMessage());
        }
    }

    @Test
    void controlMCannotChangeAFixedValue() {
        Parameter month = parameter("REPORT_MONTH", ParameterType.INTEGER, ParameterSource.FIXED).value("10").build();
        assertThrows(ReportException.class, () -> resolve(Map.of("REPORT_MONTH", "11"), month));
    }

    @Test
    void aListIsWrittenWithCommas() {
        Parameter companies = parameter("COMPANIES", ParameterType.STRING, ParameterSource.INPUT).multiple().pattern("[0-9]{2}").build();
        Map<String, Object> values = resolve(Map.of("COMPANIES", "01, 02"), companies,
                derived("COMPANY_TEXT", ParameterType.STRING, "join(COMPANIES, ' + ')"));
        assertEquals(Map.of(ReportDefinition.REPORT_ID, REPORT_ID, "COMPANIES", List.of("01", "02"), "COMPANY_TEXT", "01 + 02"), values);
        assertProblem("has an empty value", () -> resolve(Map.of("COMPANIES", "01,,02"), companies));
        assertProblem("'2' does not match the pattern", () -> resolve(Map.of("COMPANIES", "01,2"), companies));
        assertProblem("at most 2000", () -> resolve(Map.of("COMPANIES", "01" + ",01".repeat(2000)), companies));
    }

    @Test
    void onlyAllowedValuesAreAccepted() {
        Parameter rate = parameter("DIA_RATE", ParameterType.BIG_DECIMAL, ParameterSource.INPUT).allowed("2.36", "2.4").build();
        assertEquals(new BigDecimal("2.40"), resolve(Map.of("DIA_RATE", "2.40"), rate).get("DIA_RATE"));
        assertProblem("DIA_RATE: '3' is not one of 2.36, 2.4", () -> resolve(Map.of("DIA_RATE", "3"), rate));
    }

    @Test
    void aFixedValueCanBeOverriddenOnlyIfItSaysSo() {
        Parameter month = parameter("REPORT_MONTH", ParameterType.INTEGER, ParameterSource.FIXED).value("10").overridable().build();
        assertEquals(11, resolve(Map.of("REPORT_MONTH", "11"), month).get("REPORT_MONTH"));
        assertEquals(10, resolve(Map.of("REPORT_MONTH", ""), month).get("REPORT_MONTH"));
    }

    @Test
    void environmentValuesComeFromTheServerOnly() {
        assertEquals(List.of("01", "02"), resolve(Map.of(),
                parameter("COMPANIES", ParameterType.STRING, ParameterSource.ENVIRONMENT).multiple().build()).get("COMPANIES"));
        assertProblem("report.parameters.COMPANY_CD is not in this server's settings",
                () -> resolve(Map.of(), parameter("COMPANY_CD", ParameterType.STRING, ParameterSource.ENVIRONMENT).build()));
        assertProblem("REPORT_MONTH: 'x' is not a whole number",
                () -> resolve(Map.of(), parameter("REPORT_MONTH", ParameterType.INTEGER, ParameterSource.ENVIRONMENT).build()));
        assertProblem("COMPANIES is not an input parameter", () -> resolve(Map.of("COMPANIES", "03"),
                parameter("COMPANIES", ParameterType.STRING, ParameterSource.ENVIRONMENT).build()));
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
        Parameter month = parameter("REPORT_MONTH", ParameterType.INTEGER, ParameterSource.LOOKUP).query(LOOKUP_FILE).build();
        // The wrong input comes after the lookup; the lookup of this test fails if it is asked for a value.
        assertProblem("REPORT_YEAR: 'x' is not a whole number", () -> resolve(Map.of("REPORT_YEAR", "x"), month,
                input("REPORT_YEAR", ParameterType.INTEGER)));
    }

    /** Resolves a lookup parameter of a type whose query finds this value. */
    private static Object lookup(ParameterType type, Object found) {
        return resolve(Map.of(), found, parameter("YTD_START", type, ParameterSource.LOOKUP).query(LOOKUP_FILE).build()).get("YTD_START");
    }

    /** Asserts that resolving fails with a message that contains the text. */
    private static void assertProblem(String expected, Executable action) {
        String message = assertThrows(ReportException.class, action).getMessage();
        assertTrue(message.contains(expected), expected + " not in " + message);
    }

    /** Resolves parameters without lookups. */
    private static Map<String, Object> resolve(Map<String, String> inputs, Parameter... parameters) {
        return resolve(inputs, null, parameters);
    }

    /**
     * Resolves parameters with a lookup that always finds the same value.
     *
     * @param found what a lookup query finds; {@code null} if none may run
     */
    private static Map<String, Object> resolve(Map<String, String> inputs, Object found, Parameter... parameters) {
        EngineSettings settings = TestSettings.withParameters(Map.of("COMPANIES", "01,02", "REPORT_MONTH", "x"));
        LookupQuery lookups = (report, parameter, earlier) -> {
            assertNotNull(found, "no query may run");
            return new LookupQuery.Row(List.of("VALUE"), List.of(found));
        };
        return new ParameterResolver(settings, lookups).resolve(
                new ReportDefinition(REPORT_ID, "finance-reports", "POLICY_DB", TestSettings.DATABASE, List.of(parameters), List.of(), null, null), inputs, NOW);
    }
}
