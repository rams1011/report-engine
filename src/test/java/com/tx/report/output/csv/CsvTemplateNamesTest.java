package com.tx.report.output.csv;

import com.tx.report.definition.ReportDefinition.Dataset;
import com.tx.report.definition.ReportDefinition.Parameter;
import com.tx.report.definition.ReportDefinition.Shape;
import com.tx.report.definition.SqlSource;
import com.tx.report.parameter.ParameterType;
import com.tx.template.csv.CsvTemplate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Map;

import static com.tx.report.parameter.TestParameter.byName;
import static com.tx.report.parameter.TestParameter.input;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** The names in a CSV template, against a report's parameters and datasets. */
class CsvTemplateNamesTest {

    private static final Map<String, Parameter> PARAMETERS = byName(input("REPORT_YEAR", ParameterType.INTEGER),
            input("YTD_END", ParameterType.LOCAL_DATE), input("YTD_THROUGH", ParameterType.STRING));
    private static final List<Dataset> DATASETS = List.of(new Dataset("dwp", SqlSource.file("all7-dwp.sql"), null, Shape.ROWS),
            new Dataset("totals", SqlSource.file("all7-dwp-totals.sql"), null, Shape.ROW));

    @Test
    void aCorrectTemplateHasNoProblems() {
        assertEquals(List.of(), problems("""
                Company,"DIA rate, effective",Written premium,Year
                {{#each dwp}}
                {{COMPANY_CD}},{{ dwp.dia_rate }},{{WRITTEN_PREMIUM:#,##0.00}},{{report_year}},{{@root.YTD_THROUGH}}
                {{/each}}
                {{#unless dwp}}
                No data
                {{/unless}}
                {{dwp.COMPANY_CD}},{{dwp.WRITTEN_PREMIUM:0.00}}
                {{#if totals}}
                Total,{{YTD_END:MM/dd/yyyy}},{{totals.WRITTEN_PREMIUM:0.00}},{{REPORT_YEAR:0000}}
                {{/if}}
                """));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "'{{UNKNOWN}}'                           | line 1: {{UNKNOWN}}: UNKNOWN is not a parameter or a dataset",
            "'{{#each dwp}}\n{{@root.X}}\n{{/each}}' | line 2: {{@root.X}}: X is not a parameter or a dataset",
            "'{{#if NOPE}}\n{{/if}}'                 | line 1: {{#if NOPE}}: NOPE is not a parameter or a dataset",
            "'{{dwp}}'                               | line 1: {{dwp}}: dwp is a dataset; use {{dwp.COLUMN}}",
            "'{{YTD_THROUGH.X}}'                          | line 1: {{YTD_THROUGH.X}}: YTD_THROUGH is a parameter; it has no fields",
            "'{{#each other}}\n{{/each}}'            | line 1: {{#each other}}: other is not a parameter or a dataset",
            "'{{#each totals}}\n{{/each}}'           | line 1: {{#each totals}}: totals has one row (shape: row); use {{totals.COLUMN}} without a block",
            "'{{#each YTD_THROUGH}}\n{{/each}}'           | line 1: {{#each YTD_THROUGH}}: YTD_THROUGH is a parameter with one value, not a list",
            "'{{#each dwp.X}}\n{{/each}}'            | line 1: {{#each dwp.X}}: a dataset's column is not a list; use {{#each dwp}}",
            "'{{YTD_THROUGH:0.00}}'                       | line 1: {{YTD_THROUGH:0.00}}: a format is only for numbers and dates",
            "'{{REPORT_YEAR:yyyy}}'                  | line 1: {{REPORT_YEAR:yyyy}}: 'yyyy' is not a number format such as 0.00 or #,##0.00",
            "'{{YTD_END:HH:mm}}'                       | line 1: {{YTD_END:HH:mm}}: 'HH:mm' is not a format for YTD_END (LocalDate)",
            "'{{YTD_END:qqqqqqq}}'                     | line 1: {{YTD_END:qqqqqqq}}: 'qqqqqqq' is neither a number format such as 0.00 nor a date format such as yyyy-MM-dd",
            "'{{#each dwp}}\nx'                      | line 1: {{#each dwp}} has no {{/each}}"})
    void eachMistakeIsNamedWithItsLine(String template, String problem) {
        assertEquals(List.of(problem), problems(template));
    }

    /** Checks a template against the test's parameters and datasets. */
    private static List<String> problems(String template) {
        return CsvTemplateNames.problems(CsvTemplate.parse(template, ','), PARAMETERS, DATASETS);
    }
}
