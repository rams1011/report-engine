package com.tx.report;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.extension.AnnotatedElementContext;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.io.TempDirDeletionStrategy;

import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A file held open for a moment no longer fails the test that wrote it. It is opened as logback opens its log file
 * and as some virus scanners open what they check: without letting others delete it (java.io, not java.nio).
 */
@EnabledOnOs(value = OS.WINDOWS, disabledReason = "only Windows keeps a folder whose file another program has open")
class RetryingTempDirDeletionTest {

    private final AnnotatedElementContext element = mock(AnnotatedElementContext.class);
    private final ExtensionContext context = mock(ExtensionContext.class);

    @Test
    void waitsUntilTheFileIsLetGo() throws Exception {
        Path folder = folderWithLog();
        InputStream scanner = new FileInputStream(folder.resolve("logs/run.json").toFile());
        new Thread(() -> {
            sleep(500);
            close(scanner);
        }).start();

        assertFalse(TempDirDeletionStrategy.Standard.INSTANCE.delete(folder, element, context).isSuccessful(),
                "JUnit's own deletion fails while the file is open");
        assertTrue(new RetryingTempDirDeletion().delete(folder, element, context).isSuccessful());
        assertTrue(Files.notExists(folder));
    }

    @Test
    void aFileThatIsNeverLetGoLeavesTheFolderButPassesTheTest() throws Exception {
        when(context.getDisplayName()).thenReturn("aTest()");
        Path folder = folderWithLog();
        try (InputStream scanner = new FileInputStream(folder.resolve("logs/run.json").toFile())) {
            long start = System.nanoTime();
            assertTrue(new RetryingTempDirDeletion().delete(folder, element, context).isSuccessful());
            assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) >= RetryingTempDirDeletion.MAX_WAIT_MILLIS - 1_000);
        }
        assertTrue(TempDirDeletionStrategy.Standard.INSTANCE.delete(folder, element, context).isSuccessful());
    }

    private static Path folderWithLog() throws Exception {
        Path folder = Files.createTempDirectory("retrying-deletion");
        Files.createDirectories(folder.resolve("logs"));
        Files.writeString(folder.resolve("logs/run.json"), "{}\n");
        return folder;
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static void close(InputStream stream) {
        try {
            stream.close();
        } catch (Exception ignored) {
            // the test only needs the handle gone
        }
    }
}
