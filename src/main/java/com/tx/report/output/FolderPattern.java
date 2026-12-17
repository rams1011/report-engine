package com.tx.report.output;

import com.tx.report.Text;
import com.tx.report.definition.ReportDefinition.Parameter;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Folders below a destination, with parameters as in a {@link FileNamePattern}, such as {@code all7/{REPORT_YEAR}}. */
public final class FolderPattern {

    /** Either slash separates folders. */
    private static final String SEPARATOR = "[/\\\\]";

    private final List<String> names;

    /**
     * Creates a folder pattern.
     *
     * @param pattern the pattern, or {@code null} for the destination folder itself
     */
    public FolderPattern(String pattern) {
        this.names = Text.isBlank(pattern) ? List.of() : List.of(pattern.split(SEPARATOR, -1));
    }

    /**
     * Checks the pattern against the report's parameters.
     *
     * @param parameters the report's parameters by name
     * @return each problem with the pattern; empty when there are none
     */
    public List<String> problems(Map<String, Parameter> parameters) {
        List<String> problems = new ArrayList<>();
        for (String name : names) {
            problems.addAll(new FileNamePattern(name).problems(parameters));
            if (!isFolderName(name)) {
                problems.add(notAFolder(name));
            }
        }
        return problems;
    }

    /**
     * Fills the pattern with parameter values.
     *
     * @param values the parameter values by name
     * @return the name of each folder, outermost first
     * @throws IllegalArgumentException if a value is missing or does not make a folder name
     */
    public List<String> fill(Map<String, Object> values) {
        List<String> filled = new ArrayList<>();
        for (String name : names) {
            String folder = new FileNamePattern(name).fill(values);
            if (!isFolderName(folder)) {
                throw new IllegalArgumentException(notAFolder(folder));
            }
            filled.add(folder);
        }
        return filled;
    }

    /** Tells whether a name can be a folder: {@code ..} would leave the destination, and Windows drops a trailing dot or space. */
    private static boolean isFolderName(String name) {
        return !name.isBlank() && !name.endsWith(".") && !name.endsWith(" ");
    }

    /** Returns the message for a name that cannot be a folder. */
    private static String notAFolder(String name) {
        return "'" + name + "' is not a folder name; use a path such as all7/{REPORT_YEAR}, without .. and without a / at the start or end";
    }
}
