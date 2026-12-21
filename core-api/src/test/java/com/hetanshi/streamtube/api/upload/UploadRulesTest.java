package com.hetanshi.streamtube.api.upload;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class UploadRulesTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "00000020667479706d70343200000000", // mp4
            "1a45dfa39f4286810142f7810142f281", // webm, mkv
            "524946460000000041564920",         // avi
            "464c5601",                         // flv
            "3026b2758e66cf11a6d900aa0062ce6c"  // wmv
    })
    void recognisesVideoFiles(String hex) {
        assertThat(VideoSignature.matches(HexFormat.of().parseHex(hex))).isTrue();
    }

    @Test
    void rejectsOtherFiles() {
        for (String content : List.of("", "x", "MZ this is a program", "<html><body></body></html>",
                "RIFF\0\0\0\0WAVEfmt ")) {
            assertThat(VideoSignature.matches(content.getBytes(StandardCharsets.ISO_8859_1))).as(content).isFalse();
        }
    }

    @ParameterizedTest
    @CsvSource({
            "holiday.mp4, holiday.mp4",
            "my trip (1).mp4, my_trip__1_.mp4",
            "../../etc/passwd, ._._etc_passwd",
            "a;rm -rf $(x).mp4, a_rm_-rf___x_.mp4"
    })
    void storageKeysContainOnlySafeCharacters(String name, String expected) {
        assertThat(UploadService.safeName(name)).isEqualTo(expected);
    }
}
