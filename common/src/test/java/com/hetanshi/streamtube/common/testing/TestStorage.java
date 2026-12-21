package com.hetanshi.streamtube.common.testing;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.springframework.util.FileSystemUtils;

/** A real, temporary SeaweedFS server, stopped when the tests end. */
public final class TestStorage {

    public static final String ACCESS_KEY = "test-access";
    public static final String SECRET_KEY = "test-secret-key";
    public static final String ENDPOINT = start();

    private TestStorage() {
    }

    private static String start() {
        try {
            Path data = Files.createTempDirectory("storage-test");
            List<Integer> ports = freePorts(8);
            ProcessBuilder command = new ProcessBuilder(executable().toString(), "server",
                    "-dir=" + data, "-ip=127.0.0.1", "-ip.bind=127.0.0.1", "-s3", "-volume.max=50",
                    "-master.telemetry=false", "-master.volumeSizeLimitMB=64",
                    "-master.port=" + ports.get(0), "-master.port.grpc=" + ports.get(1),
                    "-volume.port=" + ports.get(2), "-volume.port.grpc=" + ports.get(3),
                    "-filer.port=" + ports.get(4), "-filer.port.grpc=" + ports.get(5),
                    "-s3.port=" + ports.get(6), "-s3.port.grpc=" + ports.get(7));
            command.environment().put("AWS_ACCESS_KEY_ID", ACCESS_KEY);
            command.environment().put("AWS_SECRET_ACCESS_KEY", SECRET_KEY);
            Process server = command.redirectErrorStream(true)
                    .redirectOutput(data.resolve("server.log").toFile()).start();
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                server.destroyForcibly();
                server.onExit().join();
                FileSystemUtils.deleteRecursively(data.toFile());
            }));
            awaitPort(ports.get(6), server, data);
            return "http://127.0.0.1:" + ports.get(6);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Path executable() {
        return Stream.of(System.getenv("SEAWEEDFS_BIN"), "../tools/seaweedfs/weed.exe", "../tools/seaweedfs/weed")
                .filter(path -> path != null && Files.isRegularFile(Path.of(path)))
                .map(path -> Path.of(path).toAbsolutePath().normalize())
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "SeaweedFS is missing: run scripts/storage.ps1 -InstallOnly or set SEAWEEDFS_BIN"));
    }

    private static List<Integer> freePorts(int count) throws IOException {
        List<ServerSocket> sockets = new ArrayList<>();
        try {
            for (int i = 0; i < count; i++) {
                sockets.add(new ServerSocket(0));
            }
            return sockets.stream().map(ServerSocket::getLocalPort).toList();
        } finally {
            for (ServerSocket socket : sockets) {
                socket.close();
            }
        }
    }

    private static void awaitPort(int port, Process server, Path data) throws IOException {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(45));
        while (server.isAlive() && Instant.now().isBefore(deadline)) {
            try (Socket ignored = new Socket("127.0.0.1", port)) {
                return;
            } catch (IOException notYet) {
                try {
                    Thread.sleep(200);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
            }
        }
        throw new IllegalStateException("SeaweedFS did not start:\n" + Files.readString(data.resolve("server.log")));
    }
}
