package com.hetanshi.streamtube.api.upload;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Set;

/** Recognises video files by their first bytes, because names and content types are easy to fake. */
final class VideoSignature {

    static final int BYTES_NEEDED = 16;

    /** Types of the first box in MP4 and QuickTime files. */
    private static final Set<String> MP4_BOXES = Set.of("ftyp", "moov", "mdat", "wide", "free", "skip");

    private VideoSignature() {
    }

    static boolean matches(byte[] head) {
        return MP4_BOXES.contains(text(head, 4, 4))
                || startsWith(head, 0x1A, 0x45, 0xDF, 0xA3)                             // Matroska, WebM
                || (text(head, 0, 4).equals("RIFF") && text(head, 8, 4).equals("AVI ")) // AVI
                || text(head, 0, 3).equals("FLV")
                || startsWith(head, 0x00, 0x00, 0x01, 0xBA)                             // MPEG program stream
                || startsWith(head, 0x30, 0x26, 0xB2, 0x75)                             // WMV
                || (startsWith(head, 0x47) && head.length >= BYTES_NEEDED);             // MPEG transport stream
    }

    private static String text(byte[] head, int from, int length) {
        return head.length < from + length ? "" : new String(head, from, length, StandardCharsets.ISO_8859_1);
    }

    private static boolean startsWith(byte[] head, int... expected) {
        byte[] prefix = new byte[expected.length];
        for (int i = 0; i < expected.length; i++) {
            prefix[i] = (byte) expected[i];
        }
        return head.length >= prefix.length && Arrays.equals(head, 0, prefix.length, prefix, 0, prefix.length);
    }
}
