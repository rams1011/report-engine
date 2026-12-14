package com.tx.report.output;

import com.tx.report.Text;
import com.tx.report.definition.ReportDefinition.Parameter;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Folders below a destination, with parameters as in a {@link FileNamePattern}: {@code all7/{REPORT_YEAR}}. */
public final class FolderPattern {

    /** Either slash separates folders. */
    private static final String SEPARATOR = "[/\\\\]";

    private final List<String> names;

    /** @param pattern {@code null} for the destination folder itself */
    public FolderPattern(String pattern) {
        this.names = Text.isBlank(pattern) ? List.of() : List.of(pattern.split(SEPARATOR, -1));
    }

    /** What is wrong with the pattern itself, given the report's parameters. */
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
     * The name of each folder, from the outermost.
     *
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

    /** {@code ..} would leave the destination, and Windows ignores dots and spaces at the end of a name. */
    private static boolean isFolderName(String name) {
        return !name.isBlank() && !name.endsWith(".") && !name.endsWith(" ");
    }

    private static String notAFolder(String name) {
        return "'" + name + "' is not a folder name; use a path such as all7/{REPORT_YEAR}, without .. and without a / at the start or end";
    }
}
