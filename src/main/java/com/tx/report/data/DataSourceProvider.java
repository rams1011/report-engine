package com.tx.report.data;

import com.tx.report.definition.ReportDefinition;

import javax.sql.DataSource;

/** Finds the real database behind the logical name a report definition uses. */
public interface DataSourceProvider {

    /**
     * Returns the database for a logical name.
     *
     * @param name   the logical name used in the definition
     * @param report the report that reads it, whose database settings apply
     * @return the database
     * @throws com.tx.report.run.ReportException with exit code 3 if this server has no such data source
     */
    DataSource get(String name, ReportDefinition report);

    /**
     * Describes the database behind a logical name, for the log. Never contains a password or other secret.
     *
     * @param name the logical name
     * @return the description, such as the server and database name
     */
    String describe(String name);
}
