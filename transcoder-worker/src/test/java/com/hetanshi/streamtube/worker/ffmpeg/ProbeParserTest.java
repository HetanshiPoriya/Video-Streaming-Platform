package com.hetanshi.streamtube.worker.ffmpeg;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.hetanshi.streamtube.worker.InvalidMediaException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

class ProbeParserTest {

    private final ProbeParser parser = new ProbeParser(JsonMapper.shared());

    @Test
    void readsSizeLengthAndSound() {
        assertThat(parser.parse("""
                {"streams":[{"index":0,"codec_type":"audio"},
                            {"index":1,"codec_type":"video","width":1920,"height":1080,"r_frame_rate":"30/1"}],
                 "format":{"duration":"12.480000"}}"""))
                .isEqualTo(new ProbeResult(1, 1920, 1080, 12.48, true));
    }

    @Test
    void appliesTheRotationOfPhoneVideos() {
        ProbeResult result = parser.parse("""
                {"streams":[{"index":0,"codec_type":"video","width":1920,"height":1080,
                             "side_data_list":[{"side_data_type":"Display Matrix","rotation":-90}]}],
                 "format":{"duration":"5"}}""");
        assertThat(result).isEqualTo(new ProbeResult(0, 1080, 1920, 5, false));
        assertThat(result.isPortrait()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", "not json", "{}",
            // a song whose cover art counts as a video stream
            "{\"streams\":[{\"codec_type\":\"audio\"},{\"codec_type\":\"video\",\"width\":500,\"height\":500,"
                    + "\"disposition\":{\"attached_pic\":1}}],\"format\":{\"duration\":\"200\"}}",
            // a picture has no length
            "{\"streams\":[{\"codec_type\":\"video\",\"width\":500,\"height\":500}],\"format\":{}}"
    })
    void rejectsFilesThatAreNotVideos(String output) {
        assertThatThrownBy(() -> parser.parse(output)).isInstanceOf(InvalidMediaException.class);
    }

    @Test
    void readsProgressLines() {
        assertThat(Ffmpeg.secondsDone("out_time_us=1500000")).isEqualTo(1.5);
        assertThat(Ffmpeg.secondsDone("out_time_us=N/A")).isNegative();
        assertThat(Ffmpeg.secondsDone("frame=42")).isNegative();
    }
}
