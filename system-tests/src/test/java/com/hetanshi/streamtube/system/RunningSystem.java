package com.hetanshi.streamtube.system;

import com.hetanshi.streamtube.common.testing.TestStorage;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.awaitility.Awaitility;
import org.springframework.kafka.test.EmbeddedKafkaKraftBroker;

/**
 * The packaged API and workers as real processes, with temporary PostgreSQL, Kafka and storage servers.
 * They run in an empty folder, so they cannot find the developer's own .env file.
 */
final class RunningSystem implements AutoCloseable {

    private final Path folder;
    private final EmbeddedPostgres postgres;
    private final EmbeddedKafkaKraftBroker kafka = new EmbeddedKafkaKraftBroker(1, 6);
    private final List<Process> programs = new ArrayList<>();
    final String api;

    RunningSystem(Path folder) throws IOException {
        this.folder = folder;
        this.postgres = EmbeddedPostgres.start();
        kafka.afterPropertiesSet();
        int port = freePort();
        this.api = "http://127.0.0.1:" + port;
        Process process = start("core-api", List.of("--server.port=" + port,
                "--spring.datasource.url=" + postgres.getJdbcUrl("postgres", "postgres"),
                "--spring.datasource.username=postgres", "--spring.datasource.password=postgres",
                "--streamtube.auth.jwt-secret=test-only-secret-that-is-long-enough-for-hs256",
                "--streamtube.upload.part-size=5MB", "--streamtube.notifications.poll-interval=500ms",
                "--management.server.port=0"));
        Awaitility.await().atMost(Duration.ofSeconds(90)).pollInterval(Duration.ofMillis(300)).until(() -> {
            if (!process.isAlive()) {
                throw new IllegalStateException("The API stopped:\n" + logs());
            }
            return answers(api + "/api/trending");
        });
    }

    /** A worker that is killed is noticed after 6 seconds here instead of 45. */
    Process startWorker() throws IOException {
        return start("transcoder-worker", List.of("--server.port=0",
                "--spring.kafka.consumer.properties.session.timeout.ms=6000",
                "--spring.kafka.consumer.properties.heartbeat.interval.ms=1000"));
    }

    /** Like pulling the plug: the worker gets no chance to finish or clean up. */
    static void kill(Process program) {
        List<ProcessHandle> children = program.descendants().toList(); // a running FFmpeg
        program.destroyForcibly().onExit().join();
        children.forEach(ProcessHandle::destroyForcibly);
        children.forEach(child -> child.onExit().join());
    }

    String logs() throws IOException {
        StringBuilder text = new StringBuilder();
        try (Stream<Path> files = Files.list(folder)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".log")).sorted().toList()) {
                List<String> lines = Files.readAllLines(file);
                text.append("== ").append(file.getFileName()).append('\n');
                lines.stream().skip(Math.max(0, lines.size() - 40)).forEach(line -> text.append(line).append('\n'));
            }
        }
        return text.toString();
    }

    @Override
    public void close() throws IOException {
        programs.stream().filter(Process::isAlive).forEach(RunningSystem::kill);
        kafka.destroy();
        postgres.close();
    }

    private Process start(String module, List<String> arguments) throws IOException {
        List<String> command = new ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx512m",
                "-Djava.io.tmpdir=" + folder, "-jar", jar(module).toString(),
                "--spring.kafka.bootstrap-servers=" + kafka.getBrokersAsString(),
                "--streamtube.storage.endpoint=" + TestStorage.ENDPOINT,
                "--streamtube.storage.public-endpoint=" + TestStorage.ENDPOINT,
                "--streamtube.storage.access-key=" + TestStorage.ACCESS_KEY,
                "--streamtube.storage.secret-key=" + TestStorage.SECRET_KEY));
        command.addAll(arguments);
        Path log = folder.resolve(programs.size() + "-" + module + ".log");
        Process program = new ProcessBuilder(command).directory(folder.toFile())
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        programs.add(program);
        return program;
    }

    private static Path jar(String module) throws IOException {
        try (Stream<Path> files = Files.list(Path.of("..", module, "target"))) {
            return files.filter(path -> path.getFileName().toString().matches(module + "-.*\\.jar"))
                    .findFirst().orElseThrow().toAbsolutePath().normalize();
        }
    }

    private static boolean answers(String url) {
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(HttpRequest.newBuilder(URI.create(url)).build(),
                    HttpResponse.BodyHandlers.discarding()).statusCode() == 200;
        } catch (IOException notYet) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }
}
