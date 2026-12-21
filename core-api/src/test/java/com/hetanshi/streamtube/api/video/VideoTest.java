package com.hetanshi.streamtube.api.video;

import static com.hetanshi.streamtube.api.video.VideoStatus.ABORTED;
import static com.hetanshi.streamtube.api.video.VideoStatus.DELETED;
import static com.hetanshi.streamtube.api.video.VideoStatus.FAILED;
import static com.hetanshi.streamtube.api.video.VideoStatus.PROCESSING;
import static com.hetanshi.streamtube.api.video.VideoStatus.READY;
import static com.hetanshi.streamtube.api.video.VideoStatus.UPLOADED;
import static com.hetanshi.streamtube.api.video.VideoStatus.UPLOADING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.hetanshi.streamtube.api.common.ApiException;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class VideoTest {

    @Test
    void onlyTheDocumentedTransitionsAreAllowed() {
        Map<VideoStatus, Set<VideoStatus>> allowed = Map.of(
                UPLOADING, Set.of(UPLOADED, ABORTED),
                UPLOADED, Set.of(PROCESSING, DELETED),
                PROCESSING, Set.of(READY, FAILED, DELETED),
                READY, Set.of(DELETED),
                FAILED, Set.of(UPLOADED, DELETED),
                ABORTED, Set.of(DELETED),
                DELETED, Set.of());

        for (VideoStatus from : VideoStatus.values()) {
            for (VideoStatus to : VideoStatus.values()) {
                assertThat(from.canBecome(to)).as(from + " -> " + to).isEqualTo(allowed.get(from).contains(to));
            }
        }
    }

    @Test
    void anUploadCannotBeFinishedTwice() {
        Video video = upload(100, 10);
        video.markUploaded();

        assertThatThrownBy(video::markUploaded).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> video.markAborted("late")).isInstanceOf(ApiException.class);
    }

    @Test
    void theLastPartHoldsTheRemainder() {
        Video uneven = upload(25, 10);
        assertThat(uneven.getTotalParts()).isEqualTo(3);
        assertThat(uneven.sizeOfPart(1)).isEqualTo(10);
        assertThat(uneven.sizeOfPart(3)).isEqualTo(5);

        Video even = upload(20, 10);
        assertThat(even.getTotalParts()).isEqualTo(2);
        assertThat(even.sizeOfPart(2)).isEqualTo(10);

        assertThat(upload(5L << 30, 10L << 20).getTotalParts()).isEqualTo(512);
    }

    private static Video upload(long size, long partSize) {
        return Video.newUpload(UUID.randomUUID(), UUID.randomUUID(), "t", "t.mp4", size, "key", "upload", partSize);
    }
}
