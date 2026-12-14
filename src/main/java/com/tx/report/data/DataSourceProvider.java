package com.tx.report.data;

import com.tx.report.definition.ReportDefinition;

import javax.sql.DataSource;

/** Finds the real database behind the logical name a report definition uses. */
public interface DataSourceProvider {

    /**
     * @param report the report that reads it, whose database settings apply
     * @throws com.tx.report.run.ReportException with exit code 3 if this server has no such data source
     */
    DataSource get(String name, ReportDefinition report);

    /** Which database the name stands for, for the log. Never contains a password or other secret. */
    String describe(String name);
}
