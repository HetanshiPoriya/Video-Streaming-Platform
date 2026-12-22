package com.hetanshi.streamtube.worker;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WorkFoldersTest {

    @Test
    void deletesOnlyOldFoldersOfWorkers(@TempDir Path parent) throws IOException {
        WorkFolders folders = new WorkFolders(parent);
        Path running = folders.create();
        Path abandoned = folders.create();
        Files.createDirectories(abandoned.resolve("hls/v0"));
        Files.writeString(abandoned.resolve("hls/v0/seg_000.ts"), "x");
        Path ofAnotherProgram = Files.createDirectory(parent.resolve("other"));
        FileTime old = FileTime.from(Instant.now().minus(Duration.ofHours(25)));
        Files.setLastModifiedTime(abandoned, old);
        Files.setLastModifiedTime(ofAnotherProgram, old);

        folders.deleteAbandoned();

        assertThat(abandoned).doesNotExist();
        assertThat(running).exists();
        assertThat(ofAnotherProgram).exists();
    }
}
