package com.tx.report.data;

import com.tx.report.definition.ReportDefinition.Parameter;
import com.tx.report.parameter.ParameterType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static com.tx.report.parameter.TestParameter.byName;
import static com.tx.report.parameter.TestParameter.input;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** The path of an API call, with its parameters. */
class ApiPathTest {

    private static final Map<String, Parameter> PARAMETERS = byName(input("YEAR", ParameterType.INTEGER),
            input("AS_OF", ParameterType.LOCAL_DATE), input("NAME", ParameterType.STRING));

    @Test
    void valuesAreEncodedAndDatesWrittenAsIso() {
        ApiPath path = new ApiPath("/v1/sales/{NAME}?year={YEAR}&month={MONTH:00}&on={ON}&at={AT}&states={STATES}&rate={RATE}");
        ApiPath.Filled filled = path.fill(Map.of("NAME", "A&B / Ltd ü", "YEAR", 2026, "MONTH", 3, "ON", LocalDate.of(2026, 10, 31),
                "AT", LocalDateTime.of(2026, 10, 31, 14, 30), "STATES", List.of("MA", "NH"), "RATE", new BigDecimal("1E+3")),
                name -> false);
        assertEquals("/v1/sales/A%26B%20%2F%20Ltd%20%C3%BC?year=2026&month=03&on=2026-10-31&at=2026-10-31T14%3A30%3A00"
                + "&states=MA%2CNH&rate=1000", filled.path());
        assertEquals(filled.path(), filled.logged());
        assertEquals(List.of("NAME", "YEAR", "MONTH", "ON", "AT", "STATES", "RATE"), path.names());
    }

    @Test
    void sensitiveValuesAreHiddenInTheLog() {
        ApiPath.Filled filled = new ApiPath("/v1/accounts/{ACCOUNT}?year={YEAR}").fill(Map.of("ACCOUNT", "12-345", "YEAR", 2026),
                "ACCOUNT"::equals);
        assertEquals("/v1/accounts/12-345?year=2026", filled.path());
        assertEquals("/v1/accounts/*****?year=2026", filled.logged());
    }

    @Test
    void aMissingValueIsNamed() {
        assertEquals("YEAR has no value, but the path of the API call needs it",
                assertThrows(IllegalArgumentException.class, () -> new ApiPath("/v1/{YEAR}").fill(Map.of(), name -> false)).getMessage());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '"', value = {
            "v1/sales                  | 'v1/sales' must start with one /, such as /v1/policies; the address is in the API's settings",
            "//other.example.com/x     | '//other.example.com/x' must start with one /, such as /v1/policies; the address is in the API's settings",
            "/v1?next=https://x        | '/v1?next=https://x' may not contain ://, #, \\, braces or spaces outside {NAME}",
            "/v1/sales#top             | '/v1/sales#top' may not contain ://, #, \\, braces or spaces outside {NAME}",
            "\"/v1/{YEAR}/{ NAME }\"   | { NAME } is not a parameter",
            "/v1/{AREA}                | {AREA} is not a parameter",
            "/v1/{YEAR:yyyy}           | 'yyyy' is not a format for YEAR (Integer)",
            "/v1/{AS_OF:qqqq-HH}       | 'qqqq-HH' is not a format for AS_OF (LocalDate)"})
    void mistakes(String path, String problem) {
        assertEquals(List.of(problem), new ApiPath(path).problems(PARAMETERS));
    }

    @Test
    void aCorrectPathHasNoProblems() {
        assertEquals(List.of(), new ApiPath("/v1/sales?year={YEAR}&as-of={AS_OF:yyyyMMdd}&name={NAME}").problems(PARAMETERS));
    }
}
