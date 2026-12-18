package com.tx.report.output;

import com.tx.report.Text;
import com.tx.report.definition.ReportDefinition;
import com.tx.report.definition.ReportDefinition.Parameter;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A complete folder that a definition names itself, such as {@code //server/reports/{REPORT_ENV}/all7/{REPORT_YEAR}}.
 * The part before the first folder with a parameter is fixed and must be a complete path; the folders from there on
 * are a {@link FolderPattern}, so a value can never take the file out of the fixed part.
 */
public final class DestinationFolder {

    /** Either slash separates folders. */
    private static final String SEPARATORS = "/\\";
    private static final String ENVIRONMENT_PLACEHOLDER = "{" + ReportDefinition.REPORT_ENV + "}";
    /** An environment's name, to check a folder whose fixed start contains {@code {REPORT_ENV}}. */
    private static final String SAMPLE_ENVIRONMENT = "uat";

    private final String folder;
    /** The fixed start, up to and with the separator before the first folder with a parameter. */
    private final String fixed;
    private final FolderPattern rest;

    /**
     * Creates a destination folder.
     *
     * @param folder the folder as the definition writes it
     */
    public DestinationFolder(String folder) {
        this.folder = folder;
        int brace = folder.indexOf('{');
        int cut = brace < 0 ? folder.length() - 1 : lastSeparatorBefore(folder, brace);
        this.fixed = folder.substring(0, cut + 1);
        this.rest = new FolderPattern(folder.substring(cut + 1));
    }

    /**
     * Returns the folder with {@code {REPORT_ENV}} filled in, as a run in that environment sees it.
     *
     * @param environment the environment's name, such as {@code uat}
     * @return the folder for that environment
     */
    public DestinationFolder in(String environment) {
        return new DestinationFolder(folder.replace(ENVIRONMENT_PLACEHOLDER, environment));
    }

    /**
     * Checks the folder against the report's parameters.
     *
     * @param parameters the parameters file and folder names may use, by name
     * @return each problem with the folder; empty when there are none
     */
    public List<String> problems(Map<String, Parameter> parameters) {
        List<String> problems = new ArrayList<>();
        // A run fills REPORT_ENV first, so a server or share may depend on the environment.
        DestinationFolder run = in(SAMPLE_ENVIRONMENT);
        run.fixedPath().ifPresentOrElse(path -> {
            if (run.fixedNames().stream().anyMatch(name -> name.equals(".") || name.equals(".."))) {
                problems.add("'" + folder + "' must not contain . or .. folders");
            }
        }, () -> problems.add("'" + folder + "' must start with a complete path, such as D:/reports or //server/share,"
                + " before its first {parameter}"));
        problems.addAll(run.rest.problems(parameters));
        return problems;
    }

    /**
     * Returns the fixed start of the folder, before its first folder with a parameter.
     *
     * @return the fixed start
     * @throws IllegalArgumentException if it is not a complete path
     */
    public Path root() {
        return fixedPath().orElseThrow(() -> new IllegalArgumentException(
                "destination.folder '" + folder + "' does not start with a complete path"));
    }

    /**
     * Fills the folder with parameter values.
     *
     * @param values the parameter values by name
     * @return the folder
     * @throws IllegalArgumentException if a value is missing or does not make a folder name
     */
    public Path fill(Map<String, Object> values) {
        Path root = root();
        Path filled = root;
        for (String name : rest.fill(values)) {
            filled = filled.resolve(name);
        }
        filled = filled.normalize();
        if (!filled.startsWith(root)) {
            throw new IllegalArgumentException(filled + " is outside " + root);
        }
        return filled;
    }

    /** Returns the fixed start as a complete path, or empty when it is not one. */
    private Optional<Path> fixedPath() {
        if (Text.isBlank(fixed)) {
            return Optional.empty();
        }
        try {
            Path path = Path.of(fixed);
            return path.isAbsolute() ? Optional.of(path.normalize()) : Optional.empty();
        } catch (InvalidPathException invalid) {
            return Optional.empty();
        }
    }

    /** Returns the folder names in the fixed start. */
    private List<String> fixedNames() {
        return List.of(fixed.split("[/\\\\]"));
    }

    /** Returns the position of the last separator before a position, or -1 when there is none. */
    private static int lastSeparatorBefore(String text, int end) {
        for (int i = end - 1; i >= 0; i--) {
            if (SEPARATORS.indexOf(text.charAt(i)) >= 0) {
                return i;
            }
        }
        return -1;
    }

    @Override
    public String toString() {
        return folder;
    }
}
