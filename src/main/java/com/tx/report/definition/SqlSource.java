package com.tx.report.definition;

/**
 * Where a query's SQL is: in a file ({@code query}) or in the definition itself ({@code sql}). One of the two is set.
 *
 * @param file the SQL file's name, relative to the definitions folder; {@code null} for SQL in the definition
 * @param text the SQL; {@code null} for a file
 */
public record SqlSource(String file, String text) {

    /** Returns the SQL in a file. */
    public static SqlSource file(String name) {
        return new SqlSource(name, null);
    }

    /** Returns SQL written in the definition. */
    public static SqlSource text(String sql) {
        return new SqlSource(null, sql);
    }

    /** Returns the SQL, read from its file if it has one. */
    public String read(ResourceStore resources) {
        return file == null ? text : resources.readText(file);
    }

    /** Names the SQL for messages and the log: its file, or that it is in the definition. */
    @Override
    public String toString() {
        return file == null ? "sql in the definition" : file;
    }
}
