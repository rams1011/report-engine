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

/** The path of an API call, with the All7 YTD report's parameters. */
class ApiPathTest {

    private static final Map<String, Parameter> PARAMETERS = byName(input("REPORT_YEAR", ParameterType.INTEGER),
            input("YTD_END", ParameterType.LOCAL_DATE), input("COMPANY_CD", ParameterType.STRING));

    @Test
    void valuesAreEncodedAndDatesWrittenAsIso() {
        ApiPath path = new ApiPath("/v1/all7/{SURCHARGE_TEXT}?year={REPORT_YEAR}&month={REPORT_MONTH:00}&to={YTD_END}"
                + "&at={RUN_TIMESTAMP}&companies={COMPANIES}&rate={DIA_RATE}");
        ApiPath.Filled filled = path.fill(Map.of("SURCHARGE_TEXT", "A&B / Late ü", "REPORT_YEAR", 2026, "REPORT_MONTH", 3,
                "YTD_END", LocalDate.of(2026, 10, 31), "RUN_TIMESTAMP", LocalDateTime.of(2026, 10, 31, 14, 30),
                "COMPANIES", List.of("01", "02"), "DIA_RATE", new BigDecimal("1E+3")), name -> false);
        assertEquals("/v1/all7/A%26B%20%2F%20Late%20%C3%BC?year=2026&month=03&to=2026-10-31&at=2026-10-31T14%3A30%3A00"
                + "&companies=01%2C02&rate=1000", filled.path());
        assertEquals(filled.path(), filled.logged());
        assertEquals(List.of("SURCHARGE_TEXT", "REPORT_YEAR", "REPORT_MONTH", "YTD_END", "RUN_TIMESTAMP", "COMPANIES", "DIA_RATE"),
                path.names());
    }

    @Test
    void sensitiveValuesAreHiddenInTheLog() {
        ApiPath.Filled filled = new ApiPath("/v1/all7/{COMPANY_CD}?year={REPORT_YEAR}")
                .fill(Map.of("COMPANY_CD", "01", "REPORT_YEAR", 2026), "COMPANY_CD"::equals);
        assertEquals("/v1/all7/01?year=2026", filled.path());
        assertEquals("/v1/all7/*****?year=2026", filled.logged());
    }

    @Test
    void aMissingValueIsNamed() {
        assertEquals("REPORT_YEAR has no value, but the path of the API call needs it",
                assertThrows(IllegalArgumentException.class, () -> new ApiPath("/v1/{REPORT_YEAR}").fill(Map.of(), name -> false)).getMessage());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '"', value = {
            "v1/all7                   | 'v1/all7' must start with one /, such as /v1/policies; the address is in the API's settings",
            "//other.example.com/x     | '//other.example.com/x' must start with one /, such as /v1/policies; the address is in the API's settings",
            "/v1?next=https://x        | '/v1?next=https://x' may not contain ://, #, \\, braces or spaces outside {NAME}",
            "/v1/all7#top              | '/v1/all7#top' may not contain ://, #, \\, braces or spaces outside {NAME}",
            "\"/v1/{REPORT_YEAR}/{ COMPANY_CD }\" | { COMPANY_CD } is not a parameter",
            "/v1/{COMPANY}             | {COMPANY} is not a parameter",
            "/v1/{REPORT_YEAR:yyyy}    | 'yyyy' is not a format for REPORT_YEAR (Integer)",
            "/v1/{YTD_END:qqqq-HH}     | 'qqqq-HH' is not a format for YTD_END (LocalDate)"})
    void mistakes(String path, String problem) {
        assertEquals(List.of(problem), new ApiPath(path).problems(PARAMETERS));
    }

    @Test
    void aCorrectPathHasNoProblems() {
        assertEquals(List.of(), new ApiPath("/v1/all7/dwp?year={REPORT_YEAR}&to={YTD_END:yyyyMMdd}&company={COMPANY_CD}").problems(PARAMETERS));
    }
}
