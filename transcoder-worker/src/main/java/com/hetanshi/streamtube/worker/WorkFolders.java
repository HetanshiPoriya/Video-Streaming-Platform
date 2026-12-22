package com.hetanshi.streamtube.worker;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.util.FileSystemUtils;

/** Each job works in its own temporary folder. A worker that is killed cannot delete it, so others do that later. */
@Component
class WorkFolders {

    private static final Logger log = LoggerFactory.getLogger(WorkFolders.class);

    private static final String PREFIX = "streamtube-transcode-";
    /** Much longer than any job may take, because workers on one computer share the parent folder. */
    private static final Duration ABANDONED_AFTER = Duration.ofDays(1);

    private final Path parent;

    @Autowired
    WorkFolders() {
        this(Path.of(System.getProperty("java.io.tmpdir")));
    }

    WorkFolders(Path parent) {
        this.parent = parent;
    }

    Path create() throws IOException {
        return Files.createTempDirectory(parent, PREFIX);
    }

    @Scheduled(fixedDelayString = "PT1H")
    void deleteAbandoned() throws IOException {
        List<Path> folders;
        try (Stream<Path> files = Files.list(parent)) {
            folders = files.filter(path -> path.getFileName().toString().startsWith(PREFIX)).toList();
        }
        Instant before = Instant.now().minus(ABANDONED_AFTER);
        for (Path folder : folders) {
            try {
                if (Files.getLastModifiedTime(folder).toInstant().isBefore(before)) {
                    FileSystemUtils.deleteRecursively(folder);
                    log.info("Deleted {}, left behind by a worker that was stopped", folder);
                }
            } catch (IOException e) {
                log.warn("Could not delete {}: {}", folder, e.toString()); // or another worker was faster
            }
        }
    }
}
