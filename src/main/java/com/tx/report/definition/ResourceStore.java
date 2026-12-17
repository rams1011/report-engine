package com.tx.report.definition;

import java.nio.charset.StandardCharsets;

/**
 * Reads the SQL files and templates that definitions refer to. The setting {@code report.resource-store} chooses
 * the implementation.
 */
public interface ResourceStore {

    /**
     * Reads a resource's bytes.
     *
     * @param name the resource's name relative to the definitions folder, such as {@code finance/sql/all7-dwp.sql}
     * @return the content
     * @throws com.tx.report.run.ReportException with exit code 3 if there is no such resource
     */
    byte[] read(String name);

    /**
     * Reads a UTF-8 text resource, such as a query, without the byte order mark that SQL Server tools put first.
     *
     * @param name the resource's name relative to the definitions folder
     * @return the text
     * @throws com.tx.report.run.ReportException with exit code 3 if there is no such resource
     */
    default String readText(String name) {
        String text = new String(read(name), StandardCharsets.UTF_8);
        return text.startsWith("\uFEFF") ? text.substring(1) : text;
    }
}
