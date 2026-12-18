package com.tx.report;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/** Engine settings for tests that build them without Spring. */
public final class TestSettings {

    public static final String ENVIRONMENT = "test";
    /** Short, so that a test of an unreachable database does not wait. */
    public static final DatabaseSettings DATABASE =
            new DatabaseSettings(Duration.ofSeconds(5), Duration.ofSeconds(60), Duration.ofSeconds(5), false);

    private TestSettings() {
    }

    /** Returns settings with a definitions folder. */
    public static EngineSettings settings(Path definitionsFolder) {
        return new EngineSettings(ENVIRONMENT, definitionsFolder, Map.of(), Map.of(), List.of(), Map.of(), DATABASE, Map.of());
    }

    /** Returns settings with values for environment parameters. */
    public static EngineSettings withParameters(Map<String, String> parameters) {
        return new EngineSettings(ENVIRONMENT, null, Map.of(), Map.of(), List.of(), parameters, DATABASE, Map.of());
    }

    /** Returns settings of an environment with destinations. */
    public static EngineSettings withDestinations(String environment, Map<String, EngineSettings.Destination> destinations) {
        return new EngineSettings(environment, null, Map.of(), destinations, List.of(), Map.of(), DATABASE, Map.of());
    }
}
