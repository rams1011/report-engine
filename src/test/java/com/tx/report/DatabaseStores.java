package com.tx.report;

import com.tx.report.definition.ReportDefinition;
import com.tx.report.definition.ReportDefinition.Dataset;
import com.tx.report.definition.ReportDefinition.Output;
import com.tx.report.definition.ReportDefinition.Parameter;
import com.tx.report.definition.ReportDefinitionStore;
import com.tx.report.definition.ResourceStore;
import com.tx.report.definition.SqlSource;
import com.tx.report.parameter.ParameterSource;
import com.tx.report.parameter.ParameterType;
import com.tx.report.run.ReportException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.stereotype.Component;

import java.util.List;

/** Stores that keep everything in tables, to prove that the engine does not depend on YAML or files. Only for tests. */
final class DatabaseStores {

    static final String TABLES = """
            CREATE TABLE report(id VARCHAR(50), owner VARCHAR(50), datasource VARCHAR(50), template VARCHAR(100), file_name VARCHAR(200),
                destination VARCHAR(50));
            CREATE TABLE report_parameter(report_id VARCHAR(50), position INT, name VARCHAR(50), type VARCHAR(20), source VARCHAR(20),
                multiple BOOLEAN, required BOOLEAN, fixed_value VARCHAR(100), expression VARCHAR(200), query VARCHAR(100));
            CREATE TABLE report_dataset(report_id VARCHAR(50), position INT, name VARCHAR(50), query VARCHAR(100));
            CREATE TABLE report_resource(name VARCHAR(100), content VARBINARY(1000000));
            """;

    /** Every report of these tables gets this query timeout. */
    private static final int QUERY_TIMEOUT_SECONDS = 60;

    private DatabaseStores() {
    }

    /** Returns access to the fixture's database. */
    private static JdbcTemplate database() {
        return new JdbcTemplate(new DriverManagerDataSource(EngineFixture.DATABASE));
    }

    @Component
    @ConditionalOnProperty(name = "report.definition-store", havingValue = "database")
    static class Definitions implements ReportDefinitionStore {

        @Override
        public ReportDefinition load(String reportId) {
            List<Parameter> parameters = database().query("SELECT * FROM report_parameter WHERE report_id = ? ORDER BY position",
                    (row, i) -> new Parameter(row.getString("name"), ParameterType.valueOf(row.getString("type")),
                            ParameterSource.valueOf(row.getString("source")), row.getBoolean("multiple"), false, null, null, List.of(), null,
                            row.getBoolean("required"), null, row.getString("fixed_value"), false, row.getString("expression"),
                            row.getString("query") == null ? null : SqlSource.file(row.getString("query")), null), reportId);
            List<Dataset> datasets = database().query("SELECT * FROM report_dataset WHERE report_id = ? ORDER BY position",
                    (row, i) -> new Dataset(row.getString("name"), SqlSource.file(row.getString("query")), null,
                            ReportDefinition.Shape.ROWS), reportId);
            return database().query("SELECT * FROM report WHERE id = ?",
                    (row, i) -> new ReportDefinition(row.getString("id"), row.getString("owner"), row.getString("datasource"), TestSettings.DATABASE,
                            parameters, datasets, new Output(ReportDefinition.OutputType.EXCEL, row.getString("template"),
                            row.getString("file_name"), Output.DEFAULT_MAX_ROWS, ReportDefinition.WhenEmpty.PRODUCE, ReportDefinition.TextFormats.DEFAULT, null),
                            new ReportDefinition.Destination(row.getString("destination"), null, null)), reportId)
                    .stream().findFirst().orElseThrow(() -> ReportException.invalid("There is no report " + reportId));
        }

        @Override
        public List<String> reportIds() {
            return database().queryForList("SELECT id FROM report ORDER BY id", String.class);
        }
    }

    @Component
    @ConditionalOnProperty(name = "report.resource-store", havingValue = "database")
    static class Resources implements ResourceStore {

        @Override
        public byte[] read(String name) {
            return database().queryForList("SELECT content FROM report_resource WHERE name = ?", byte[].class, name)
                    .stream().findFirst().orElseThrow(() -> ReportException.invalid(name + " does not exist"));
        }
    }
}
