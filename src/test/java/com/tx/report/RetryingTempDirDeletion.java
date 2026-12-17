package com.tx.report;

import org.junit.jupiter.api.extension.AnnotatedElementContext;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.io.TempDirDeletionStrategy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Deletes a test's {@code @TempDir} folder, waiting for Windows to let go of its files. Every test uses it, through
 * {@code junit.jupiter.tempdir.deletion.strategy.default} in {@code junit-platform.properties}.
 *
 * <p>On Windows a file that another program has open, such as Defender or the search indexer reading a log or Excel
 * file the test has just written, is only marked for deletion, and its folder cannot be deleted until that program
 * is done. JUnit's own deletion tries once, so the test failed now and then. This one tries again for up to
 * {@value #MAX_WAIT_MILLIS} ms. If the folder still cannot be deleted, it is left in the temp folder with a warning
 * and the test does not fail: the test itself has passed.</p>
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
