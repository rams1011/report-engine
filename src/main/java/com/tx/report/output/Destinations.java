package com.tx.report.output;

import com.tx.report.EngineSettings;
import com.tx.report.definition.ReportDefinition;
import com.tx.report.run.ExitCode;
import com.tx.report.run.ReportException;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Works out the folder of a report's file and writes it there. The folder is a destination of the environment's
 * settings, or a complete folder the definition names itself, which must then be below one of the environment's
 * {@code allowed-folders}, if it has any. A file gets its final name only when it is complete.
 */
@Component
public class Destinations {

    /** Writes a report file's content. */
    public interface Content {

        /**
         * Writes the content.
         *
         * @param file stream of the file being written
         * @throws IOException if the content cannot be written
         */
        void writeTo(OutputStream file) throws IOException;
    }

    /** A file being written has this extension until it is complete. */
    private static final String PART_EXTENSION = ".part";
    private static final String REPORT_PREFIX = "report-";
    private static final String CHECK_PREFIX = "check-";

    private final Map<String, EngineSettings.Destination> destinations;
    private final List<Path> allowedFolders;
    private final String environment;

    /** Creates the destinations in the settings. */
    Destinations(EngineSettings settings) {
        this.destinations = settings.destinations();
        this.allowedFolders = settings.allowedFolders().stream().map(folder -> Path.of(folder).normalize()).toList();
        this.environment = settings.env();
    }

    /**
     * Returns the values file and folder names are filled with: the parameter values and {@code REPORT_ENV}.
     *
     * @param values the parameter values by name
     * @return the values by name
     */
    public Map<String, Object> nameValues(Map<String, Object> values) {
        Map<String, Object> names = new HashMap<>(values);
        names.put(ReportDefinition.REPORT_ENV, environment);
        return names;
    }

    /**
     * Returns the folder for one run of a report.
     *
     * @param destination the report's destination
     * @param values      the parameter values by name
     * @return the folder
     * @throws ReportException          with exit code 3 if this environment has no such destination, or the folder is
     *                                  not allowed
     * @throws IllegalArgumentException if a value cannot be used in the path
     */
    public Path folder(ReportDefinition.Destination destination, Map<String, Object> values) {
        if (destination.folder() != null) {
            return ownFolder(destination).fill(nameValues(values));
        }
        Path root = root(destination.target());
        Path folder = root;
        for (String name : new FolderPattern(destination.path()).fill(nameValues(values))) {
            folder = folder.resolve(name);
        }
        folder = folder.normalize();
        if (!folder.startsWith(root)) {
            throw new IllegalArgumentException(folder + " is outside the destination " + destination.target());
        }
        return folder;
    }

    /**
     * Checks that this environment has the report's destination, or allows its own folder.
     *
     * @param destination the report's destination
     * @throws ReportException with exit code 3 if this environment has no such destination, or the folder is not
     *                         allowed
     */
    public void require(ReportDefinition.Destination destination) {
        if (destination.folder() != null) {
            ownFolder(destination);
        } else {
            root(destination.target());
        }
    }

    /**
     * Describes a destination for messages: {@code destination FINANCE_REPORTS} or {@code folder D:/reports/uat}.
     *
     * @param destination the report's destination
     * @return the description, with the folder's fixed start for a folder of the report's own
     */
    public String describe(ReportDefinition.Destination destination) {
        return destination.folder() != null ? "folder " + ownFolder(destination).root()
                : "destination " + destination.target();
    }

    /**
     * Returns a definition's own folder in this environment, after checking that it is allowed.
     *
     * @throws ReportException with exit code 3 if the folder is not below one of the allowed folders
     */
    private DestinationFolder ownFolder(ReportDefinition.Destination destination) {
        DestinationFolder folder = new DestinationFolder(destination.folder()).in(environment);
        Path root;
        try {
            root = folder.root();
        } catch (IllegalArgumentException invalid) {
            throw ReportException.invalid(invalid.getMessage());
        }
        if (!allowedFolders.isEmpty() && allowedFolders.stream().noneMatch(root::startsWith)) {
            throw ReportException.invalid("destination.folder " + root + " is not below a folder of report.allowed-folders"
                    + " in environment " + environment + ": " + String.join(", ", allowedFolders.stream().map(Path::toString).toList()));
        }
        return folder;
    }

    /** Returns a destination's folder. */
    private Path root(String target) {
        return EngineSettings.named(destinations, target, "This environment has no destination " + target).path();
    }

    /**
     * Checks that files can be created in a destination: for a folder of the report's own, in its fixed start.
     *
     * @param destination the report's destination
     * @throws ReportException with exit code 3 if the destination is unknown or not allowed, or files cannot be
     *                         created there
     */
    public void checkWritable(ReportDefinition.Destination destination) {
        Path folder = destination.folder() != null ? ownFolder(destination).root() : root(destination.target());
        try {
            Files.createDirectories(folder);
            Files.delete(Files.createTempFile(folder, CHECK_PREFIX, PART_EXTENSION));
        } catch (IOException failure) {
            throw ReportException.invalid("can't write to " + describe(destination) + ": " + failure);
        }
    }

    /**
     * Writes a report file through a {@code .part} file, which is renamed once complete.
     *
     * @param folder   the folder to write to
     * @param fileName the file's final name
     * @param content  writes the file's content
     * @return the written file
     * @throws ReportException with exit code 1 if the file cannot be written
     */
    public Path write(Path folder, String fileName, Content content) {
        Path target = folder.resolve(fileName);
        Path temporary = null;
        try {
            Files.createDirectories(folder);
            temporary = Files.createTempFile(folder, REPORT_PREFIX, PART_EXTENSION);
            try (OutputStream file = Files.newOutputStream(temporary)) {
                content.writeTo(file);
            }
            return Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException failure) {
            throw new ReportException(ExitCode.TEMPORARY_FAILURE, "Could not write " + target + ": " + failure, failure);
        } finally {
            deleteIfLeft(temporary);
        }
    }

    /** Deletes a {@code .part} file left by a failed write. */
    private static void deleteIfLeft(Path temporary) {
        try {
            if (temporary != null) {
                Files.deleteIfExists(temporary);
            }
        } catch (IOException ignored) {
            // The report's own result matters more than a leftover .part file.
        }
    }
}
