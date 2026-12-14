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

/** The folders finished reports are written to. A file gets its final name only when it is complete. */
@Component
public class Destinations {

    public interface Content {
        void writeTo(OutputStream file) throws IOException;
    }

    /** A file being written has this extension until it is complete. */
    private static final String PART_EXTENSION = ".part";
    private static final String REPORT_PREFIX = "report-";
    private static final String CHECK_PREFIX = "check-";

    private final Map<String, EngineSettings.Destination> destinations;

    Destinations(EngineSettings settings) {
        this.destinations = settings.destinations();
    }

    /**
     * The folder for one run of a report.
     *
     * @throws ReportException          with exit code 3 if this environment has no such destination
     * @throws IllegalArgumentException if a value can't be used in the path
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

    /** @throws ReportException with exit code 3 if this environment has no such destination */
    public void require(String target) {
        root(target);
    }

    private Path root(String target) {
        return EngineSettings.named(destinations, target, "This environment has no destination " + target).path();
    }

    /** @throws ReportException with exit code 3 if files can't be created in the destination */
    public void checkWritable(String target) {
        Path folder = root(target);
        try {
            Files.createDirectories(folder);
            Files.delete(Files.createTempFile(folder, CHECK_PREFIX, PART_EXTENSION));
        } catch (IOException failure) {
            throw ReportException.invalid("can't write to destination " + target + ": " + failure);
        }
    }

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
