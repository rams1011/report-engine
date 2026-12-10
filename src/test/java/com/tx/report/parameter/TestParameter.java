package com.tx.report.parameter;

import com.tx.report.definition.ReportDefinition.Parameter;

import java.math.BigDecimal;
import java.util.List;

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
    private String query;

    private TestParameter(String name, ParameterType type, ParameterSource source) {
        this.name = name;
        this.type = type;
        this.source = source;
    }

    public static TestParameter parameter(String name, ParameterType type, ParameterSource source) {
        return new TestParameter(name, type, source);
    }

    public TestParameter multiple() {
        multiple = true;
        return this;
    }

    public TestParameter sensitive() {
        sensitive = true;
        return this;
    }

    public TestParameter range(int from, int to) {
        min = BigDecimal.valueOf(from);
        max = BigDecimal.valueOf(to);
        return this;
    }

    public TestParameter allowed(String... values) {
        allowed = List.of(values);
        return this;
    }

    public TestParameter pattern(String regex) {
        pattern = regex;
        return this;
    }

    public TestParameter required() {
        required = true;
        return this;
    }

    public TestParameter defaultValue(String text) {
        defaultValue = text;
        return this;
    }

    public TestParameter value(String text) {
        value = text;
        return this;
    }

    public TestParameter overridable() {
        overridable = true;
        return this;
    }

    public TestParameter expression(String text) {
        expression = text;
        return this;
    }

    public TestParameter query(String file) {
        query = file;
        return this;
    }

    public Parameter build() {
        return new Parameter(name, type, source, multiple, sensitive, min, max, allowed, pattern, required, defaultValue, value,
                overridable, expression, query, null);
    }
}
