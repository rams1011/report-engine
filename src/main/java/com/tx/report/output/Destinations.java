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
import java.util.Map;

/** Writes finished reports to their destination folders. A file gets its final name only when it is complete. */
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

    /** Creates the destinations in the settings. */
    Destinations(EngineSettings settings) {
        this.destinations = settings.destinations();
    }

    /**
     * Returns the folder for one run of a report.
     *
     * @param destination the report's destination and folder pattern
     * @param values      the parameter values by name
     * @return the folder
     * @throws ReportException          with exit code 3 if this environment has no such destination
     * @throws IllegalArgumentException if a value cannot be used in the path
     */
    public Path folder(ReportDefinition.Destination destination, Map<String, Object> values) {
        Path root = root(destination.target());
        Path folder = root;
        for (String name : new FolderPattern(destination.path()).fill(values)) {
            folder = folder.resolve(name);
        }
        folder = folder.normalize();
        if (!folder.startsWith(root)) {
            throw new IllegalArgumentException(folder + " is outside the destination " + destination.target());
        }
        return folder;
    }

    /**
     * Checks that this environment has a destination.
     *
     * @param target the destination's logical name
     * @throws ReportException with exit code 3 if this environment has no such destination
     */
    public void require(String target) {
        root(target);
    }

    /** Returns a destination's folder. */
    private Path root(String target) {
        return EngineSettings.named(destinations, target, "This environment has no destination " + target).path();
    }

    /**
     * Checks that files can be created in a destination.
     *
     * @param target the destination's logical name
     * @throws ReportException with exit code 3 if files cannot be created there
     */
    public void checkWritable(String target) {
        Path folder = root(target);
        try {
            Files.createDirectories(folder);
            Files.delete(Files.createTempFile(folder, CHECK_PREFIX, PART_EXTENSION));
        } catch (IOException failure) {
            throw ReportException.invalid("can't write to destination " + target + ": " + failure);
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
