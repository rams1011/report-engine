package com.tx.report.data;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** An API date field's text, read with the pattern the API uses or as ISO text. */
class DateFieldTest {

    @Test
    void readsTheApisOwnPatterns() {
        assertEquals(LocalDate.of(2026, 10, 31), DateField.of("PREMIUM_MONTH:dd/MM/yyyy").read("31/10/2026"));
        assertEquals(LocalDate.of(2026, 10, 31), DateField.of("PREMIUM_MONTH: yyyyMMdd ").read("20261031"));
        assertEquals(LocalDate.of(2026, 10, 31), DateField.of("PREMIUM_MONTH:dd-MMM-yyyy").read("31-OCT-2026"));
        assertEquals(LocalDateTime.of(2026, 10, 31, 14, 30), DateField.of("RUN_TIMESTAMP:MM/dd/yyyy hh:mm a").read("10/31/2026 02:30 PM"));
        assertEquals(LocalTime.of(14, 30), DateField.of("RUN_TIME:HH:mm").read("14:30"));
        assertEquals(ZonedDateTime.of(2026, 10, 31, 14, 30, 0, 0, ZoneOffset.ofHours(-5)),
                DateField.of("SURCHARGE_MONTH:dd/MM/yyyy HH:mm XXX").read("31/10/2026 14:30 -05:00"));
        assertEquals(LocalDate.of(2026, 10, 31), DateField.of("PREMIUM_MONTH").read("2026-10-31"), "no pattern: ISO text");
    }

    @Test
    void textThatDoesNotMatchIsNotADate() {
        DateField field = DateField.of("PREMIUM_MONTH:dd/MM/yyyy");
        assertNull(field.read("2026-10-31"));
        assertNull(field.read("31/02/2026"), "no 31 February, rather than another day");
        assertNull(field.read("10/31/2026"));
        assertNull(field.read("31/10/2026 14:30"));
        assertNull(DateField.of("PREMIUM_MONTH").read("31/10/2026"));
    }

    @Test
    void aNameAndItsPatternAreSplitAtTheFirstColon() {
        DateField field = DateField.of("RUN_TIME:HH:mm:ss");
        assertEquals("RUN_TIME", field.name());
        assertEquals("HH:mm:ss", field.pattern());
        assertEquals("RUN_TIME:HH:mm:ss", field.toString());
        assertEquals(Optional.empty(), DateField.of("PREMIUM_MONTH").problem());
        assertEquals(Optional.empty(), DateField.of("RUN_TIMESTAMP:dd/MM/yyyy HH:mm:ss.SSS").problem());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '"', value = {
            "PREMIUM_MONTH:            | the pattern after PREMIUM_MONTH: is missing",
            "PREMIUM_MONTH:dd/MM/yyyy ll | 'dd/MM/yyyy ll' is not a date pattern",
            "PREMIUM_MONTH:MM/yyyy     | 'MM/yyyy' doesn't give a whole date",
            "RUN_TIMESTAMP:dd/MM/yyyy hh:mm | 'dd/MM/yyyy hh:mm' doesn't give a whole date, time, or date and time",
            "PREMIUM_MONTH:'month'     | ''month'' doesn't give a whole date"})
    void findsPatternsThatCantReadADate(String entry, String problem) {
        String found = DateField.of(entry).problem().orElseThrow();
        assertTrue(found.startsWith(problem), found);
    }
}
