package com.mycloud.compute.vmm;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * Executes container CLI commands via {@link ProcessBuilder}.
 *
 * Prepends the configured CLI binary to every command, captures stdout and stderr
 * separately, and classifies failures as transient or terminal based on stderr content.
 */
class CLIExecutor {

    private static final List<String> TRANSIENT_PATTERNS = List.of(
            "connection refused",
            "daemon not running",
            "timeout"
    );

    private final ContainerRuntimeConfig config;

    CLIExecutor(ContainerRuntimeConfig config) {
        this.config = config;
    }

    /**
     * Executes a CLI command and returns stdout on success.
     *
     * @param args command arguments (CLI binary is prepended automatically)
     * @return stdout output from the process
     * @throws VMMException on timeout (transient), non-zero exit, IOException, or InterruptedException
     */
    String execute(String... args) throws VMMException {
        List<String> command = buildCommand(args);
        Process process = startProcess(command);

        try {
            boolean finished = process.waitFor(config.timeoutSeconds(), TimeUnit.SECONDS);

            if (!finished) {
                process.destroyForcibly();
                throw new VMMException(
                        "CLI command timed out after " + config.timeoutSeconds() + "s: " + command,
                        true
                );
            }

            String stdout = readStream(process.inputReader());
            String stderr = readStream(process.errorReader());

            if (process.exitValue() != 0) {
                boolean isTransient = isTransientError(stderr);
                throw new VMMException(
                        "CLI command failed (exit " + process.exitValue() + "): " + stderr,
                        isTransient
                );
            }

            return stdout;

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new VMMException("CLI command interrupted: " + command, e, true);
        }
    }

    private List<String> buildCommand(String... args) {
        List<String> command = new ArrayList<>(args.length + 1);
        command.add(config.cliBinary());
        for (String arg : args) {
            command.add(arg);
        }
        return command;
    }

    private Process startProcess(List<String> command) throws VMMException {
        ProcessBuilder pb = new ProcessBuilder(command);
        pb.redirectErrorStream(false);
        try {
            return pb.start();
        } catch (IOException e) {
            throw new VMMException("Failed to start CLI process: " + command, e, true);
        }
    }

    private String readStream(java.io.Reader reader) {
        try (BufferedReader br = new BufferedReader(reader)) {
            return br.lines().collect(Collectors.joining("\n"));
        } catch (IOException e) {
            return "";
        }
    }

    private boolean isTransientError(String stderr) {
        if (stderr == null) {
            return false;
        }
        String lower = stderr.toLowerCase();
        return TRANSIENT_PATTERNS.stream().anyMatch(lower::contains);
    }
}
