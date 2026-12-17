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

import static com.tx.report.Text.isBlank;

/** Turns the text from Control-M and the report's other sources into typed, checked values. */
@Component
public class ParameterResolver {

    private final EngineSettings settings;
    private final LookupQuery lookups;

    /**
     * Creates the resolver.
     *
     * @param settings this server's settings, for {@code environment} parameters
     * @param lookups  runs {@code lookup} parameters' queries
     */
    public ParameterResolver(EngineSettings settings, LookupQuery lookups) {
        this.settings = settings;
        this.lookups = lookups;
    }

    /**
     * Resolves the parameters in the order they are declared. An optional one without a value is {@code null}.
     *
     * @param report       a validated definition
     * @param inputs       the values from Control-M
     * @param runTimestamp when the run started, for {@code RUN_TIMESTAMP}
     * @return the values by name
     * @throws ReportException with exit code 3, listing every problem, or as a lookup query fails
     */
    public Map<String, Object> resolve(ReportDefinition report, Map<String, String> inputs, LocalDateTime runTimestamp) {
        List<String> problems = new ArrayList<>();
        for (String name : inputs.keySet()) {
            if (report.parameter(name).filter(Parameter::acceptsInput).isEmpty()) {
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

    /** Resolves the parameters, with or without running lookup queries, and collects the problems. */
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

    /** Tells whether a message about the parameter could contain its value; without one, "is required" is safe to show. */
    private boolean hasValue(Parameter parameter, Map<String, String> inputs) {
        return switch (parameter.source()) {
            case INPUT -> !isBlank(inputs.get(parameter.name())) || parameter.defaultValue() != null;
            case ENVIRONMENT -> !isBlank(settings.parameters().get(parameter.name()));
            case LOOKUP -> false; // what a query finds is hidden in lookup()
            default -> true;
        };
    }

    /** Resolves an {@code input} parameter from Control-M's text or its default. */
    private static Object input(Parameter parameter, String text) {
        String given = isBlank(text) ? parameter.defaultValue() : text;
        if (given != null) {
            return ParameterValue.parse(parameter, given);
        }
        if (parameter.required()) {
            throw new IllegalArgumentException("is required");
        }
        return null;
    }

    /** Resolves a {@code fixed} parameter from its value, or from Control-M's text when it may be overridden. */
    private static Object fixed(Parameter parameter, String override) {
        return ParameterValue.parse(parameter, isBlank(override) ? parameter.value() : override);
    }

    /**
     * Resolves an {@code environment} parameter from this server's settings.
     *
     * @param parameter the parameter
     * @return the value
     * @throws IllegalArgumentException if this server's settings have no valid value for the parameter
     */
    public Object environment(Parameter parameter) {
        String text = settings.parameters().get(parameter.name());
        if (isBlank(text)) {
            throw new IllegalArgumentException("report.parameters." + parameter.name() + " is not in this server's settings");
        }
        return ParameterValue.parse(parameter, text);
    }

    /** Resolves a {@code derived} parameter from its expression. */
    private static Object derived(Parameter parameter, Map<String, Object> earlier) {
        return ParameterValue.check(parameter, ParameterValue.derive(parameter, earlier));
    }

    /** Resolves a {@code lookup} parameter, running its query once for all lookups that share it. */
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
