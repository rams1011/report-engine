package com.tx.report;

import org.junit.jupiter.api.extension.AnnotatedElementContext;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.io.TempDirDeletionStrategy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Deletes a test's {@code @TempDir} folder, retrying for up to {@value #MAX_WAIT_MILLIS} ms while Windows still holds
 * one of its files, for example while Defender scans a file the test wrote. A folder that stays held is left in the
 * temp folder with a warning instead of failing the test. It is set for every test in
 * {@code junit-platform.properties}.
 */
public final class RetryingTempDirDeletion implements TempDirDeletionStrategy {

    static final long MAX_WAIT_MILLIS = 10_000;
    private static final long FIRST_PAUSE_MILLIS = 50;
    private static final long LONGEST_PAUSE_MILLIS = 1_000;

    @Override
    public DeletionResult delete(Path folder, AnnotatedElementContext element, ExtensionContext context) throws IOException {
        long deadline = System.nanoTime() + MAX_WAIT_MILLIS * 1_000_000;
        long pause = FIRST_PAUSE_MILLIS;
        while (true) {
            DeletionResult result = Standard.INSTANCE.delete(folder, element, context);
            if (result.isSuccessful() || Files.notExists(folder)) {
                return DeletionResult.builder(folder).build();
            }
            if (System.nanoTime() + pause * 1_000_000 > deadline) {
                System.err.println("[WARN] " + context.getDisplayName() + ": after " + MAX_WAIT_MILLIS + " ms, Windows still"
                        + " holds files in " + folder + "; it is left in the temp folder: " + result.failures().stream()
                        .map(failure -> folder.relativize(failure.path()) + " (" + failure.cause() + ")").toList());
                return DeletionResult.builder(folder).build();
            }
            try {
                Thread.sleep(pause);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return result;
            }
            pause = Math.min(pause * 2, LONGEST_PAUSE_MILLIS);
        }
    }
}
