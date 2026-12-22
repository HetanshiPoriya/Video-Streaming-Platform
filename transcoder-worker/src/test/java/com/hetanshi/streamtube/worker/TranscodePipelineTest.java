package com.hetanshi.streamtube.worker;

import static org.assertj.core.api.Assertions.assertThat;

import com.hetanshi.streamtube.common.events.Topics;
import com.hetanshi.streamtube.common.events.VideoFailed;
import com.hetanshi.streamtube.common.events.VideoProgress;
import com.hetanshi.streamtube.common.events.VideoReady;
import com.hetanshi.streamtube.common.events.VideoUploaded;
import com.hetanshi.streamtube.common.storage.StorageProperties;
import com.hetanshi.streamtube.common.testing.TestStorage;
import com.hetanshi.streamtube.worker.ffmpeg.FakeFfmpeg;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Headers;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Object;
import tools.jackson.databind.json.JsonMapper;

/** The whole worker with real Kafka and storage. Only the conversion itself is simulated. */
@SpringBootTest(properties = "streamtube.worker.retry-delay=100ms")
@EmbeddedKafka(bootstrapServersProperty = "spring.kafka.bootstrap-servers")
class TranscodePipelineTest {

    private static final List<ConsumerRecord<String, String>> OUTPUT = new CopyOnWriteArrayList<>();

    @TestConfiguration
    static class Recorder {
        @KafkaListener(groupId = "recorder", topics = {Topics.VIDEO_PROGRESS, Topics.VIDEO_READY,
                Topics.VIDEO_FAILED, Topics.VIDEO_UPLOADED_DLT})
        void record(ConsumerRecord<String, String> message, Acknowledgment ack) {
            OUTPUT.add(message);
            ack.acknowledge();
        }
    }

    @Autowired
    KafkaTemplate<String, String> kafka;
    @Autowired
    S3Client s3;
    @Autowired
    StorageProperties buckets;
    @Autowired
    JsonMapper json;
    @Autowired
    MeterRegistry meters;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("streamtube.storage.endpoint", () -> TestStorage.ENDPOINT);
        registry.add("streamtube.storage.public-endpoint", () -> TestStorage.ENDPOINT);
        registry.add("streamtube.storage.access-key", () -> TestStorage.ACCESS_KEY);
        registry.add("streamtube.storage.secret-key", () -> TestStorage.SECRET_KEY);
        registry.add("streamtube.worker.ffmpeg", FakeFfmpeg::command);
        registry.add("streamtube.worker.ffprobe", FakeFfmpeg::command);
    }

    @BeforeAll
    static void createBuckets(@Autowired S3Client s3, @Autowired StorageProperties buckets) {
        Awaitility.await().atMost(Duration.ofSeconds(30)).ignoreExceptions().until(() -> {
            for (String bucket : List.of(buckets.rawBucket(), buckets.processedBucket(), buckets.thumbnailBucket())) {
                if (s3.listBuckets().buckets().stream().noneMatch(b -> b.name().equals(bucket))) {
                    s3.createBucket(r -> r.bucket(bucket));
                }
            }
            return true;
        });
    }

    @Test
    void anUploadBecomesAStreamableVideo() throws Exception {
        UUID id = UUID.randomUUID();
        submit(id, "width=1280\nheight=720\nduration=12.5\n");

        VideoReady ready = json.readValue(await(id, Topics.VIDEO_READY, 1).getFirst().value(), VideoReady.class);

        assertThat(ready).isEqualTo(new VideoReady(id, 12.5, 1280, 720, List.of("360p", "480p", "720p"),
                "videos/" + id + "/", "thumbs/" + id + ".jpg"));
        assertThat(s3.listObjectsV2(r -> r.bucket(buckets.processedBucket()).prefix("videos/" + id)).contents())
                .extracting(S3Object::key).map(key -> key.substring(ready.hlsPrefix().length()))
                .containsExactlyInAnyOrder("master.m3u8", "v0/index.m3u8", "v0/seg_000.ts",
                        "v1/index.m3u8", "v1/seg_000.ts", "v2/index.m3u8", "v2/seg_000.ts");
        var master = s3.headObject(r -> r.bucket(buckets.processedBucket()).key(ready.hlsPrefix() + "master.m3u8"));
        assertThat(master.contentType()).isEqualTo("application/vnd.apple.mpegurl");
        assertThat(master.cacheControl()).contains("immutable");
        s3.headObject(r -> r.bucket(buckets.thumbnailBucket()).key(ready.thumbnailKey()));

        List<Integer> progress = await(id, Topics.VIDEO_PROGRESS, 18).stream()
                .map(message -> json.readValue(message.value(), VideoProgress.class).percent()).toList();
        assertThat(progress).isSorted().startsWith(0, 10).endsWith(90).hasSizeLessThan(20);
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> workDirectories() == 0);
    }

    @Test
    void theResultBelongsToTheTraceOfTheUploadAndIsMeasured() {
        double secondsBefore = meters.counter("streamtube.transcode.media.seconds").count();
        UUID id = UUID.randomUUID();
        put(id, "width=640\nheight=360\nduration=5\n");
        var sent = kafka.send(Topics.VIDEO_UPLOADED, id.toString(), job(id)).join().getProducerRecord();

        ConsumerRecord<String, String> ready = await(id, Topics.VIDEO_READY, 1).getFirst();
        assertThat(traceId(ready.headers())).isNotNull().isEqualTo(traceId(sent.headers()));
        Awaitility.await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            assertThat(meters.counter("streamtube.transcode.media.seconds").count()).isEqualTo(secondsBefore + 5);
            assertThat(meters.get("streamtube.transcode").tag("result", "ready").timer().count()).isPositive();
        });
    }

    @Test
    void aRepeatedJobIsNotTranscodedAgain() {
        UUID id = UUID.randomUUID();
        submit(id, "width=640\nheight=360\nduration=5\n");
        await(id, Topics.VIDEO_READY, 1);
        int progressEvents = output(id, Topics.VIDEO_PROGRESS).size();

        send(id);

        List<ConsumerRecord<String, String>> ready = await(id, Topics.VIDEO_READY, 2);
        assertThat(ready.get(1).value()).isEqualTo(ready.get(0).value());
        assertThat(output(id, Topics.VIDEO_PROGRESS)).hasSize(progressEvents);
    }

    @Test
    void anUnreadableFileFailsAtOnceWithAClearReason() {
        UUID id = UUID.randomUUID();
        submit(id, "this is not a video");

        VideoFailed failed = json.readValue(await(id, Topics.VIDEO_FAILED, 1).getFirst().value(), VideoFailed.class);

        assertThat(failed.reason()).isEqualTo("This file could not be read as a video");
        assertThat(output(id, Topics.VIDEO_UPLOADED_DLT)).isEmpty();
    }

    @Test
    void aVideoThatIsTooLongIsRejected() {
        UUID id = UUID.randomUUID();
        submit(id, "width=640\nheight=360\nduration=14401\n");

        assertThat(await(id, Topics.VIDEO_FAILED, 1).getFirst().value()).contains("at most 240 minutes");
    }

    @Test
    void aMissingFileFailsAtOnce() {
        UUID id = UUID.randomUUID();
        send(id);

        assertThat(await(id, Topics.VIDEO_FAILED, 1).getFirst().value()).contains("no longer exists");
    }

    @Test
    void aFailingConversionIsTriedThreeTimesThenSetAside() {
        UUID id = UUID.randomUUID();
        submit(id, "width=640\nheight=360\nduration=5\nmode=fail\n");

        VideoFailed failed = json.readValue(await(id, Topics.VIDEO_FAILED, 1).getFirst().value(), VideoFailed.class);

        assertThat(failed.reason()).doesNotContain("Conversion failed!"); // technical details stay in the log
        assertThat(await(id, Topics.VIDEO_UPLOADED_DLT, 1)).hasSize(1);
        assertThat(await(id, Topics.VIDEO_PROGRESS, 6)).filteredOn(m -> m.value().contains("\"percent\":0")).hasSize(3);
        assertThat(output(id, Topics.VIDEO_READY)).isEmpty();
    }

    @Test
    void aBrokenMessageDoesNotBlockTheQueue() {
        UUID broken = UUID.randomUUID();
        kafka.send(Topics.VIDEO_UPLOADED, 0, broken.toString(), "{not json");
        UUID next = UUID.randomUUID();
        put(next, "width=640\nheight=360\nduration=5\n");
        kafka.send(Topics.VIDEO_UPLOADED, 0, next.toString(), job(next));

        await(next, Topics.VIDEO_READY, 1);
        await(broken, Topics.VIDEO_UPLOADED_DLT, 1);
    }

    private void submit(UUID id, String content) {
        put(id, content);
        send(id);
    }

    private void put(UUID id, String content) {
        s3.putObject(r -> r.bucket(buckets.rawBucket()).key("raw/" + id), RequestBody.fromString(content));
    }

    private void send(UUID id) {
        kafka.send(Topics.VIDEO_UPLOADED, id.toString(), job(id));
    }

    private String job(UUID id) {
        return json.writeValueAsString(new VideoUploaded(id, "raw/" + id, 1));
    }

    /** The header looks like version-traceId-spanId-flags. */
    private static String traceId(Headers headers) {
        return new String(headers.lastHeader("traceparent").value(), StandardCharsets.UTF_8).split("-")[1];
    }

    private static List<ConsumerRecord<String, String>> await(UUID id, String topic, int count) {
        return Awaitility.await().atMost(Duration.ofSeconds(40))
                .until(() -> output(id, topic), found -> found.size() >= count);
    }

    private static List<ConsumerRecord<String, String>> output(UUID id, String topic) {
        return OUTPUT.stream().filter(m -> m.topic().equals(topic) && id.toString().equals(m.key())).toList();
    }

    private static long workDirectories() throws Exception {
        try (Stream<Path> files = Files.list(Path.of(System.getProperty("java.io.tmpdir")))) {
            return files.filter(path -> path.getFileName().toString().startsWith("streamtube-transcode-")).count();
        }
    }
}
