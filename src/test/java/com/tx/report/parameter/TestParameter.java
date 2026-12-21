package com.tx.report.parameter;

import com.tx.report.definition.ReportDefinition.Parameter;
import com.tx.report.definition.SqlSource;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Builds a parameter definition from only what a test cares about. */
public final class TestParameter {

    private final String name;
    private final ParameterType type;
    private final ParameterSource source;
    private boolean multiple;
    private boolean sensitive;
    private BigDecimal min;
    private BigDecimal max;
    private List<String> allowed = List.of();
    private String pattern;
    private boolean required;
    private String defaultValue;
    private String value;
    private boolean overridable;
    private String expression;
    private SqlSource query;

    /** Starts a parameter. */
    private TestParameter(String name, ParameterType type, ParameterSource source) {
        this.name = name;
        this.type = type;
        this.source = source;
    }

    /** Starts a parameter to set more of. */
    public static TestParameter parameter(String name, ParameterType type, ParameterSource source) {
        return new TestParameter(name, type, source);
    }

    /** Returns an optional {@code input} parameter. */
    public static Parameter input(String name, ParameterType type) {
        return parameter(name, type, ParameterSource.INPUT).build();
    }

    /** Returns a {@code derived} parameter. */
    public static Parameter derived(String name, ParameterType type, String expression) {
        return parameter(name, type, ParameterSource.DERIVED).expression(expression).build();
    }

    /** Returns the parameters by name, as the file and folder name patterns look them up. */
    public static Map<String, Parameter> byName(Parameter... parameters) {
        Map<String, Parameter> byName = new LinkedHashMap<>();
        Arrays.stream(parameters).forEach(parameter -> byName.put(parameter.name(), parameter));
        return byName;
    }

    /** Makes the value a list. */
    public TestParameter multiple() {
        multiple = true;
        return this;
    }

    /** Hides the value from logs and messages. */
    public TestParameter sensitive() {
        sensitive = true;
        return this;
    }

    /** Sets the minimum and maximum. */
    public TestParameter range(int from, int to) {
        min = BigDecimal.valueOf(from);
        max = BigDecimal.valueOf(to);
        return this;
    }

    /** Sets the only values allowed. */
    public TestParameter allowed(String... values) {
        allowed = List.of(values);
        return this;
    }

    /** Sets the pattern a text must match. */
    public TestParameter pattern(String regex) {
        pattern = regex;
        return this;
    }

    /** Makes the parameter required. */
    public TestParameter required() {
        required = true;
        return this;
    }

    /** Sets the default value. */
    public TestParameter defaultValue(String text) {
        defaultValue = text;
        return this;
    }

    /** Sets a fixed parameter's value. */
    public TestParameter value(String text) {
        value = text;
        return this;
    }

    /** Lets Control-M override a fixed value. */
    public TestParameter overridable() {
        overridable = true;
        return this;
    }

    /** Sets a derived parameter's expression. */
    public TestParameter expression(String text) {
        expression = text;
        return this;
    }

    /** Sets a lookup parameter's SQL file. */
    public TestParameter query(String file) {
        query = SqlSource.file(file);
        return this;
    }

    /** Returns the parameter. */
    public Parameter build() {
        return new Parameter(name, type, source, multiple, sensitive, min, max, allowed, pattern, required, defaultValue, value,
                overridable, expression, query, null);
    }
}
