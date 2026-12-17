package com.tx.report.definition;

import java.util.List;

/**
 * Reads report definitions from where they are kept. The setting {@code report.definition-store} chooses the
 * implementation.
 */
public interface ReportDefinitionStore {

    /**
     * Loads a report's definition.
     *
     * @param reportId the report ID that Control-M passes
     * @return the definition
     * @throws com.tx.report.run.ReportException with exit code 3 if there is no such report or it cannot be read
     */
    ReportDefinition load(String reportId);

    /**
     * Lists every report, for checking them all.
     *
     * @return the report IDs
     */
    List<String> reportIds();
}
