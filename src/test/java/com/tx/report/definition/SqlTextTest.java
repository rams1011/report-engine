package com.tx.report.definition;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** SQL files such as the All7 YTD report's queries. */
class SqlTextTest {

    @Test
    void findsParametersOnlyInCode() {
        SqlText sql = new SqlText("""
                -- :NOT_ME
                SELECT ':NOR_ME', 'it''s :ME_NEITHER', [a:B], "c:D" /* :E */, SUM(standard_premium) AS WRITTEN_PREMIUM
                FROM premium WHERE premium_month >= :YTD_START AND company_cd IN (:COMPANIES,:YTD_START)""");
        assertEquals(List.of("YTD_START", "COMPANIES"), List.copyOf(sql.parameters()));
        assertEquals(Optional.empty(), sql.problem());
    }

    @ParameterizedTest
    @ValueSource(strings = {"SELECT 1", "select company_cd from premium;",
            "WITH ytd AS (SELECT company_cd FROM premium) SELECT company_cd FROM ytd",
            "SELECT [update], last_update, 'DROP' FROM surcharge -- delete"})
    void acceptsQueries(String sql) {
        assertEquals(Optional.empty(), new SqlText(sql).problem());
    }

    @Test
    void findsACommentThatHidesTheRestOfTheLine() {
        assertTrue(SqlText.isCutByComment("SELECT 1 -- one FROM premium WHERE company_cd = '01'\n"));
        assertFalse(SqlText.isCutByComment("SELECT 1 -- one\nFROM premium"));
        assertFalse(SqlText.isCutByComment("SELECT '-- no comment' /* one */ FROM premium"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "DELETE FROM premium", "SELECT 1; DROP TABLE premium",
            "SELECT * INTO copy FROM premium", "WITH ytd AS (SELECT 1 a) DELETE FROM ytd", "EXEC p",
            "/* SELECT */ UPDATE surcharge SET surcharge_amount = 1"})
    void rejectsAnythingThatIsNotOneQuery(String sql) {
        assertTrue(new SqlText(sql).problem().isPresent());
    }
}
