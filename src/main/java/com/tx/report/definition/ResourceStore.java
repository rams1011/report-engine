package com.tx.report.definition;

import java.nio.charset.StandardCharsets;

/**
 * Where the SQL and templates that definitions refer to are kept. The setting {@code report.resource-store}
 * chooses the implementation.
 */
public interface ResourceStore {

    /**
     * @param name as written in the definition, such as {@code sql/all7-dwp.sql}
     * @throws com.tx.report.run.ReportException with exit code 3 if there is no such resource
     */
    byte[] read(String name);

    /** A UTF-8 text such as a query, without the byte-order mark that SQL Server tools put first. */
    default String readText(String name) {
        String text = new String(read(name), StandardCharsets.UTF_8);
        return text.startsWith("\uFEFF") ? text.substring(1) : text;
    }
}
