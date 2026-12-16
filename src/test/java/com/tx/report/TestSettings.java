package com.tx.report;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

/** Engine settings for tests that build them without Spring. */
public final class TestSettings {

    public static final String ENVIRONMENT = "test";
    /** Short, so that a test of an unreachable database does not wait. */
    public static final DatabaseSettings DATABASE =
            new DatabaseSettings(Duration.ofSeconds(5), Duration.ofSeconds(60), Duration.ofSeconds(5), false);

    private TestSettings() {
    }

    public static EngineSettings settings(Path definitionsFolder) {
        return new EngineSettings(ENVIRONMENT, definitionsFolder, Map.of(), Map.of(), Map.of(), DATABASE, Map.of());
    }

    public static EngineSettings withParameters(Map<String, String> parameters) {
        return new EngineSettings(ENVIRONMENT, null, Map.of(), Map.of(), parameters, DATABASE, Map.of());
    }

    public static EngineSettings withDestinations(String environment, Map<String, EngineSettings.Destination> destinations) {
        return new EngineSettings(environment, null, Map.of(), destinations, Map.of(), DATABASE, Map.of());
    }
}
