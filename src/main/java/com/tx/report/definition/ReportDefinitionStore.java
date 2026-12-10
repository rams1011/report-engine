package com.tx.report.definition;

import java.util.List;

/**
 * Where report definitions are kept. The setting {@code report.definition-store} chooses the implementation:
 * a new one is a component with {@code @ConditionalOnProperty(name = "report.definition-store", havingValue = "...")}.
 */
public interface ReportDefinitionStore {

    /**
     * @throws com.tx.report.run.ReportException with exit code 3 if there is no such report, or its
     *         definition cannot be read
     */
    ReportDefinition load(String reportId);

    /** The IDs of all reports, for checking them. */
    List<String> reportIds();
}
