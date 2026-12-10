package com.tx.report.data;

import javax.sql.DataSource;

/** Finds the real database behind the logical name a report definition uses. */
public interface DataSourceProvider {

    /** @throws com.tx.report.run.ReportException with exit code 3 if this server has no such data source */
    DataSource get(String name, String reportId);

    /** Which database the name stands for, for the log. Never contains a password or other secret. */
    String describe(String name);
}
