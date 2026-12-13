package com.tx.report.parameter;

import com.tx.report.EngineSettings;
import com.tx.report.definition.ReportDefinition;
import com.tx.report.definition.ReportDefinition.Parameter;
import com.tx.report.run.ReportException;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Turns the text from Control-M and the report's other sources into typed, checked values. */
@Component
public class ParameterResolver {

    private final EngineSettings settings;
    private final LookupQuery lookups;

    public ParameterResolver(EngineSettings settings, LookupQuery lookups) {
        this.settings = settings;
        this.lookups = lookups;
    }

    /**
     * Resolves the parameters in the order they are declared. An optional one without a value is {@code null}.
     *
     * @param report a validated definition
     * @param inputs the values from Control-M
     * @throws ReportException with exit code 3, listing every problem; or as the lookup query fails
     */
    public Map<String, Object> resolve(ReportDefinition report, Map<String, String> inputs, LocalDateTime runTimestamp) {
        List<String> problems = new ArrayList<>();
        for (String name : inputs.keySet()) {
            if (report.parameters().stream().noneMatch(p -> p.name().equals(name) && p.acceptsInput())) {
                problems.add(name + " is not an input parameter of this report");
            }
        }
        // First without lookups: everything that is wrong with the inputs is reported before any query runs.
        Map<String, Object> values = resolve(report, inputs, runTimestamp, false, problems);
        if (problems.isEmpty() && report.parameters().stream().anyMatch(p -> p.source() == ParameterSource.LOOKUP)) {
            values = resolve(report, inputs, runTimestamp, true, problems);
        }
        if (!problems.isEmpty()) {
            throw ReportException.invalid("The parameters of " + report.reportId() + " have problems", problems);
        }
        return Collections.unmodifiableMap(values);
    }

    private Map<String, Object> resolve(ReportDefinition report, Map<String, String> inputs, LocalDateTime runTimestamp,
                                        boolean withLookups, List<String> problems) {
        Map<String, Object> values = new LinkedHashMap<>();
        // By database and query: lookups that share one run it once and take a column each.
        Map<List<String>, LookupQuery.Row> rows = new HashMap<>();
        for (Parameter parameter : report.allParameters()) {
            Object value = null;
            try {
                value = switch (parameter.source()) {
                    case INPUT -> input(parameter, inputs.get(parameter.name()));
                    case FIXED -> fixed(parameter, inputs.get(parameter.name()));
                    case ENVIRONMENT -> environment(parameter);
                    case SYSTEM -> switch (SystemValue.valueOf(parameter.name())) {
                        case RUN_TIMESTAMP -> runTimestamp;
                    };
                    case DERIVED -> derived(parameter, values);
                    case LOOKUP -> withLookups ? lookup(report, parameter, values, rows) : null;
                };
            } catch (IllegalArgumentException invalid) {
                problems.add(parameter.name() + ": " + (parameter.sensitive() && hasValue(parameter, inputs)
                        ? ParameterValue.HIDDEN_PROBLEM : invalid.getMessage()));
            }
            values.put(parameter.name(), value);
        }
        return values;
    }

    /** An empty value counts as missing: Control-M passes {@code --NAME=} for a variable without a value. */
    private static boolean isMissing(String text) {
        return text == null || text.isBlank();
    }

    /** Whether a message about the parameter could contain its value; without one, "is required" is safe to show. */
    private boolean hasValue(Parameter parameter, Map<String, String> inputs) {
        return switch (parameter.source()) {
            case INPUT -> !isMissing(inputs.get(parameter.name())) || parameter.defaultValue() != null;
            case ENVIRONMENT -> !isMissing(settings.parameters().get(parameter.name()));
            case LOOKUP -> false; // what a query finds is hidden in lookup()
            default -> true;
        };
    }

    private static Object input(Parameter parameter, String text) {
        String given = isMissing(text) ? parameter.defaultValue() : text;
        if (given != null) {
            return ParameterValue.parse(parameter, given);
        }
        if (parameter.required()) {
            throw new IllegalArgumentException("is required");
        }
        return null;
    }

    private static Object fixed(Parameter parameter, String override) {
        return ParameterValue.parse(parameter, isMissing(override) ? parameter.value() : override);
    }

    /** @throws IllegalArgumentException if this server's settings have no valid value for the parameter */
    public Object environment(Parameter parameter) {
        String text = settings.parameters().get(parameter.name());
        if (isMissing(text)) {
            throw new IllegalArgumentException("report.parameters." + parameter.name() + " is not in this server's settings");
        }
        return ParameterValue.parse(parameter, text);
    }

    private static Object derived(Parameter parameter, Map<String, Object> earlier) {
        Object result = Expression.parse(parameter.expression()).evaluate(earlier);
        if (result != null && !parameter.type().accepts(result)) {
            throw new IllegalArgumentException(parameter.expression() + " does not give a " + parameter.type().label());
        }
        return ParameterValue.check(parameter, result);
    }

    private Object lookup(ReportDefinition report, Parameter parameter, Map<String, Object> earlier,
                          Map<List<String>, LookupQuery.Row> rows) {
        LookupQuery.Row row = rows.computeIfAbsent(List.of(report.datasourceOf(parameter), parameter.query()),
                key -> lookups.find(report, parameter, Collections.unmodifiableMap(earlier)));
        Object found;
        try {
            found = row.valueFor(parameter.name());
        } catch (IllegalArgumentException noColumn) {
            throw new IllegalArgumentException(parameter.query() + " " + noColumn.getMessage(), noColumn);
        }
        if (found == null) {
            throw new IllegalArgumentException(parameter.query() + " gave no value (NULL)");
        }
        try {
            return ParameterValue.check(parameter, parameter.type().convert(found));
        } catch (IllegalArgumentException invalid) {
            throw parameter.sensitive() ? new IllegalArgumentException(ParameterValue.HIDDEN_PROBLEM) : invalid;
        }
    }
}
