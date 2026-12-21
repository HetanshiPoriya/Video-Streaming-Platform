package com.hetanshi.streamtube.worker.ffmpeg;

import com.hetanshi.streamtube.worker.InvalidMediaException;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Reads the JSON that ffprobe prints. */
@Component
public class ProbeParser {

    private final JsonMapper json;

    public ProbeParser(JsonMapper json) {
        this.json = json;
    }

    public ProbeResult parse(String output) {
        JsonNode root;
        try {
            root = json.readTree(output);
        } catch (JacksonException e) {
            throw new InvalidMediaException("This file could not be read as a video");
        }
        JsonNode video = root.path("streams").valueStream()
                .filter(stream -> isType(stream, "video"))
                .filter(stream -> stream.path("disposition").path("attached_pic").asInt(0) == 0) // cover art
                .findFirst()
                .orElseThrow(() -> new InvalidMediaException("This file has no video in it"));
        boolean hasAudio = root.path("streams").valueStream().anyMatch(stream -> isType(stream, "audio"));

        int width = video.path("width").asInt(0);
        int height = video.path("height").asInt(0);
        double duration = root.path("format").path("duration").asDouble(0);
        if (width <= 0 || height <= 0 || duration <= 0) {
            throw new InvalidMediaException("The size or length of this video could not be read");
        }
        boolean sideways = Math.abs(rotation(video)) % 180 == 90;
        return new ProbeResult(video.path("index").asInt(0),
                sideways ? height : width, sideways ? width : height, duration, hasAudio);
    }

    private static boolean isType(JsonNode stream, String type) {
        return type.equals(stream.path("codec_type").asString(""));
    }

    private static int rotation(JsonNode video) {
        return video.path("side_data_list").valueStream()
                .map(data -> data.path("rotation").asInt(0))
                .filter(degrees -> degrees != 0)
                .findFirst().orElse(0);
    }
}
