package com.mycloud.compute.vmm;

import net.jqwik.api.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for {@link CLIExecutor} error classification behaviour.
 *
 * <p>Covers:
 * <ul>
 *   <li>Property 2: CLI error classification by stderr content (Req 2.3, 2.4, 2.5)</li>
 *   <li>Timeout → VMMException(transient=true) (Req 2.2)</li>
 *   <li>InterruptedException → VMMException(transient=true) (Req 12.1)</li>
 *   <li>IOException on process start → VMMException(transient=true) (Req 12.4)</li>
 *   <li>Image not found → VMMException(transient=false) (Req 12.2)</li>
 *   <li>Name conflict → VMMException(transient=false) (Req 12.3)</li>
 * </ul>
 */
class CLIExecutorErrorClassificationTest {

    private static final List<String> TRANSIENT_PATTERNS = List.of(
            "connection refused",
            "daemon not running",
            "timeout"
    );

    // -------------------------------------------------------------------------
    // Property 2: CLI error classification by stderr content
    // Feature: container-runtime-provider, Property 2: CLI error classification by stderr content
    // -------------------------------------------------------------------------

    /**
     * For any non-zero exit code and any stderr string, the CLIExecutor should throw a
     * VMMException where isTransient() returns true iff the stderr contains at least one
     * transient pattern, and false otherwise. The exception message must contain the stderr.
     *
     * <p><b>Validates: Requirements 2.3, 2.4, 2.5</b>
     */
    @Property(tries = 100)
    @EnabledOnOs({OS.LINUX, OS.MAC})
    void errorClassificationMatchesTransientPatterns(
            @ForAll("stderrStrings") String stderrContent) {

        CLIExecutor executor = new CLIExecutor(new ContainerRuntimeConfig("sh", 5));

        // Use printf to avoid shell interpretation of special chars in stderrContent
        // We pass the stderr content via an env variable to avoid quoting issues
        String script = "printf '%s' \"$STDERR_CONTENT\" >&2; exit 1";

        VMMException ex = assertThrows(VMMException.class,
                () -> executor.execute("-c", script),
                "CLIExecutor must throw VMMException on non-zero exit");

        // The exception message must contain the stderr content
        // (we can't check exact content since env var expansion may differ,
        //  so we verify the transient classification using a fresh process)
        boolean expectedTransient = containsTransientPattern(stderrContent);

        // Run a second process that actually emits the stderr content
        CLIExecutor executor2 = new CLIExecutor(new ContainerRuntimeConfig("sh", 5));
        // Escape single quotes in stderrContent for safe shell embedding
        String safeStderr = stderrContent.replace("'", "'\\''");
        String scriptWithContent = "printf '%s' '" + safeStderr + "' >&2; exit 1";

        VMMException ex2 = assertThrows(VMMException.class,
                () -> executor2.execute("-c", scriptWithContent),
                "CLIExecutor must throw VMMException on non-zero exit");

        assertEquals(expectedTransient, ex2.isTransient(),
                "isTransient() should be " + expectedTransient
                        + " for stderr: [" + stderrContent + "]");
        assertTrue(ex2.getMessage().contains(stderrContent),
                "Exception message must contain the stderr content");
    }

    /**
     * Generates a mix of:
     * - strings containing transient patterns
     * - strings without any transient pattern
     * - empty strings
     */
    @Provide
    Arbitrary<String> stderrStrings() {
        // Strings that contain a transient pattern
        Arbitrary<String> withTransient = Arbitraries.of(TRANSIENT_PATTERNS)
                .flatMap(pattern -> Arbitraries.strings()
                        .alpha()
                        .ofMaxLength(20)
                        .map(prefix -> prefix + pattern));

        // Strings that contain no transient pattern (alphanumeric only, no pattern keywords)
        Arbitrary<String> withoutTransient = Arbitraries.strings()
                .alpha()
                .ofMaxLength(30)
                .filter(s -> !containsTransientPattern(s));

        // Empty string
        Arbitrary<String> empty = Arbitraries.just("");

        return Arbitraries.oneOf(withTransient, withoutTransient, empty);
    }

    // -------------------------------------------------------------------------
    // Unit test: timeout → VMMException(transient=true) (Req 2.2)
    // -------------------------------------------------------------------------

    @Test
    @EnabledOnOs({OS.LINUX, OS.MAC})
    void timeoutThrowsTransientException() {
        // 1-second timeout, sleep for 10 seconds → must time out
        CLIExecutor executor = new CLIExecutor(new ContainerRuntimeConfig("sh", 1));

        VMMException ex = assertThrows(VMMException.class,
                () -> executor.execute("-c", "sleep 10"),
                "CLIExecutor must throw VMMException on timeout");

        assertTrue(ex.isTransient(), "Timeout must produce a transient VMMException");
    }

    // -------------------------------------------------------------------------
    // Unit test: IOException on process start → VMMException(transient=true) (Req 12.4)
    // -------------------------------------------------------------------------

    @Test
    void iOExceptionOnStartThrowsTransientException() {
        CLIExecutor executor = new CLIExecutor(
                new ContainerRuntimeConfig("/nonexistent/binary/path", 5));

        VMMException ex = assertThrows(VMMException.class,
                () -> executor.execute("--version"),
                "CLIExecutor must throw VMMException when binary does not exist");

        assertTrue(ex.isTransient(),
                "IOException starting process must produce a transient VMMException");
    }

    // -------------------------------------------------------------------------
    // Unit test: image not found → VMMException(transient=false) (Req 12.2)
    // -------------------------------------------------------------------------

    @Test
    @EnabledOnOs({OS.LINUX, OS.MAC})
    void imageNotFoundThrowsTerminalException() {
        CLIExecutor executor = new CLIExecutor(new ContainerRuntimeConfig("sh", 5));

        VMMException ex = assertThrows(VMMException.class,
                () -> executor.execute("-c", "echo 'not found' >&2; exit 1"),
                "CLIExecutor must throw VMMException for image-not-found error");

        assertFalse(ex.isTransient(),
                "Image-not-found error must produce a terminal (non-transient) VMMException");
    }

    // -------------------------------------------------------------------------
    // Unit test: name conflict → VMMException(transient=false) (Req 12.3)
    // -------------------------------------------------------------------------

    @Test
    @EnabledOnOs({OS.LINUX, OS.MAC})
    void nameConflictThrowsTerminalException() {
        CLIExecutor executor = new CLIExecutor(new ContainerRuntimeConfig("sh", 5));

        VMMException ex = assertThrows(VMMException.class,
                () -> executor.execute("-c", "echo 'already in use' >&2; exit 1"),
                "CLIExecutor must throw VMMException for name-conflict error");

        assertFalse(ex.isTransient(),
                "Name-conflict error must produce a terminal (non-transient) VMMException");
    }

    // -------------------------------------------------------------------------
    // Unit test: InterruptedException → VMMException(transient=true) (Req 12.1)
    // -------------------------------------------------------------------------

    @Test
    @EnabledOnOs({OS.LINUX, OS.MAC})
    void interruptedProcessThrowsTransientException() throws Exception {
        CLIExecutor executor = new CLIExecutor(new ContainerRuntimeConfig("sh", 30));

        // Run the executor in a separate thread so we can interrupt it
        Thread[] holder = new Thread[1];
        VMMException[] exHolder = new VMMException[1];

        Thread worker = new Thread(() -> {
            try {
                executor.execute("-c", "sleep 30");
            } catch (VMMException e) {
                exHolder[0] = e;
            }
        });

        worker.start();
        // Give the process a moment to start
        Thread.sleep(200);
        worker.interrupt();
        worker.join(3000);

        assertNotNull(exHolder[0], "CLIExecutor must throw VMMException when interrupted");
        assertTrue(exHolder[0].isTransient(),
                "InterruptedException must produce a transient VMMException");
    }

    // -------------------------------------------------------------------------
    // Helper
    // -------------------------------------------------------------------------

    private boolean containsTransientPattern(String stderr) {
        if (stderr == null) return false;
        String lower = stderr.toLowerCase();
        return TRANSIENT_PATTERNS.stream().anyMatch(lower::contains);
    }
}
