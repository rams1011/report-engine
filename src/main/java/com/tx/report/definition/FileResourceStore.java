package com.tx.report.definition;

import com.tx.report.EngineSettings;
import com.tx.report.run.ReportException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;

/** Reads SQL files and templates from the definitions folder. */
@Component
@ConditionalOnProperty(name = "report.resource-store", havingValue = "files", matchIfMissing = true)
class FileResourceStore implements ResourceStore {

    private final Path folder;

    /** Creates the store for the definitions folder in the settings. */
    FileResourceStore(EngineSettings settings) {
        this.folder = settings.requiredDefinitionsFolder();
    }

    @Override
    public byte[] read(String name) {
        Path file;
        try {
            file = folder.resolve(name).normalize();
        } catch (InvalidPathException invalid) {
            throw ReportException.invalid("'" + name + "' is not a valid file name");
        }
        if (!file.startsWith(folder)) {
            throw ReportException.invalid("'" + name + "' is outside the definitions folder");
        }
        if (!Files.isRegularFile(file)) {
            throw ReportException.invalid(file + " does not exist");
        }
        try {
            return Files.readAllBytes(file);
        } catch (IOException unreadable) {
            throw ReportException.invalid("cannot read " + file + ": " + unreadable);
        }
    }
}
