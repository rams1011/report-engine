package com.tx.report.definition;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SqlTextTest {

    @Test
    void findsParametersOnlyInCode() {
        SqlText sql = new SqlText("""
                -- :NOT_ME
                SELECT ':NOR_ME', 'it''s :ME_NEITHER', [a:B], "c:D" /* :E */
                FROM t WHERE y = :YEAR AND m IN (:MONTH,:YEAR)""");
        assertEquals(List.of("YEAR", "MONTH"), List.copyOf(sql.parameters()));
        assertEquals(Optional.empty(), sql.problem());
    }

    @ParameterizedTest
    @ValueSource(strings = {"SELECT 1", "select a from t;", "WITH x AS (SELECT 1 a) SELECT a FROM x",
            "SELECT [update], last_update, 'DROP' FROM t -- delete"})
    void acceptsQueries(String sql) {
        assertEquals(Optional.empty(), new SqlText(sql).problem());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "DELETE FROM t", "SELECT 1; DROP TABLE t", "SELECT * INTO copy FROM t",
            "WITH x AS (SELECT 1 a) DELETE FROM x", "EXEC p", "/* SELECT */ UPDATE t SET a = 1"})
    void rejectsAnythingThatIsNotOneQuery(String sql) {
        assertTrue(new SqlText(sql).problem().isPresent());
    }
}
