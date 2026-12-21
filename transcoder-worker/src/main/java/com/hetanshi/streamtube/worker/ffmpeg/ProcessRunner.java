package com.hetanshi.streamtube.worker.ffmpeg;

import jakarta.annotation.PreDestroy;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.springframework.stereotype.Component;

/** Runs external programs. Arguments are passed as a list, never through a shell, so nothing can be injected. */
@Component
public class ProcessRunner {

    private static final int LOG_TAIL_CHARS = 2000;

    private final Set<Process> running = ConcurrentHashMap.newKeySet();

    /**
     * Runs a program until it exits.
     *
     * @param log    receives the program's error output
     * @param onLine called for every line of normal output
     */
    public void run(List<String> command, Path directory, Path log, Duration timeout, Consumer<String> onLine) {
        Process process;
        try {
            process = new ProcessBuilder(command)
                    .directory(directory.toFile())
                    .redirectError(log.toFile())
                    .start();
        } catch (IOException e) {
            throw new UncheckedIOException("Could not start " + command.getFirst(), e);
        }
        running.add(process);
        // Reading the output blocks for as long as the program runs, so the time limit needs its own timer.
        CompletableFuture<Boolean> timedOut = CompletableFuture.supplyAsync(() -> {
            process.destroyForcibly();
            return true;
        }, CompletableFuture.delayedExecutor(timeout.toMillis(), TimeUnit.MILLISECONDS));
        try {
            process.getOutputStream().close();
            try (var output = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                for (String line = output.readLine(); line != null; line = output.readLine()) {
                    onLine.accept(line);
                }
            }
            int exitCode = process.waitFor();
            if (timedOut.getNow(false)) {
                throw new ProcessFailedException(command.getFirst() + " did not finish within " + timeout);
            }
            if (exitCode != 0) {
                throw new ProcessFailedException(
                        command.getFirst() + " failed with exit code " + exitCode + ": " + tail(log));
            }
        } catch (IOException e) {
            throw new ProcessFailedException(command.getFirst() + " was interrupted: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ProcessFailedException(command.getFirst() + " was interrupted");
        } finally {
            timedOut.cancel(false);
            process.destroyForcibly();
            running.remove(process);
        }
    }

    /** Without this, stopping the worker would leave FFmpeg running on its own. */
    @PreDestroy
    void stopAll() {
        running.forEach(Process::destroyForcibly);
    }

    private static String tail(Path log) throws IOException {
        String text = new String(Files.readAllBytes(log), StandardCharsets.UTF_8).strip();
        return text.substring(Math.max(0, text.length() - LOG_TAIL_CHARS));
    }
}
