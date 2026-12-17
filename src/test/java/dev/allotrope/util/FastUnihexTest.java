package dev.allotrope.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.client.gui.font.providers.UnihexProvider;
import org.junit.jupiter.api.Test;

final class FastUnihexTest {
    @Test
    void parsesAllWidthsAndCodepointLengths() throws IOException {
        String hex8 = "0123456789ABCDEF".repeat(2);   // 32 digits = 8px wide
        String hex16 = "FEDCBA9876543210".repeat(4);  // 64 digits = 16px wide
        String hex24 = "123456".repeat(16);           // 96 digits = 24px wide
        String hex32 = "DEADBEEF".repeat(16);         // 128 digits = 32px wide

        String content = "0041:" + hex8 + "\n"
                + "1F600:" + hex16 + "\n"
                + "10ABCD:" + hex24 + "\n"
                + "FFFF:" + hex32; // no trailing newline

        Map<Integer, UnihexProvider.LineData> map = new LinkedHashMap<>();
        FastUnihex.readFromStream(new ByteArrayInputStream(content.getBytes(StandardCharsets.US_ASCII)), map::put);

        assertEquals(4, map.size());

        UnihexProvider.LineData d8 = map.get(0x0041);
        assertEquals(8, d8.bitWidth());
        assertEquals(0x01 << 24, d8.line(0));
        assertEquals((byte) 0xEF << 24, d8.line(7));

        UnihexProvider.LineData d16 = map.get(0x1F600);
        assertEquals(16, d16.bitWidth());
        assertEquals((short) 0xFEDC << 16, d16.line(0));
        assertEquals((short) 0x3210 << 16, d16.line(3));

        UnihexProvider.LineData d24 = map.get(0x10ABCD);
        assertEquals(24, d24.bitWidth());
        for (int i = 0; i < 16; i++) {
            assertEquals(0x12345600, d24.line(i));
        }

        UnihexProvider.LineData d32 = map.get(0xFFFF);
        assertEquals(32, d32.bitWidth());
        for (int i = 0; i < 16; i++) {
            assertEquals(0xDEADBEEF, d32.line(i));
        }
    }

    @Test
    void handlesBufferBoundaryAndTinyReads() throws IOException {
        StringBuilder sb = new StringBuilder();
        int count = 2000; // > 140 KB, spans multiple 64 KB chunks
        String row = "A5".repeat(16);
        for (int i = 0; i < count; i++) {
            sb.append(String.format("%04X:%s\n", i, row));
        }
        byte[] bytes = sb.toString().getBytes(StandardCharsets.US_ASCII);

        // Stream returning 17 bytes at a time to stress refill & partial-line handling
        InputStream trickle = new InputStream() {
            int p;

            @Override
            public int read() {
                return p < bytes.length ? (bytes[p++] & 0xFF) : -1;
            }

            @Override
            public int read(byte[] b, int off, int len) {
                if (p >= bytes.length) {
                    return -1;
                }
                int n = Math.min(Math.min(len, 17), bytes.length - p);
                System.arraycopy(bytes, p, b, off, n);
                p += n;
                return n;
            }
        };

        int[] seen = {0};
        FastUnihex.readFromStream(trickle, (cp, data) -> {
            assertEquals(seen[0], cp);
            assertEquals(8, data.bitWidth());
            assertEquals((byte) 0xA5 << 24, data.line(0));
            seen[0]++;
        });
        assertEquals(count, seen[0]);
    }

    @Test
    void rejectsMalformedEntries() {
        byte[] badHex = ("0041:" + "0".repeat(31) + "g\n").getBytes(StandardCharsets.US_ASCII);
        assertThrows(IllegalArgumentException.class,
                () -> FastUnihex.readFromStream(new ByteArrayInputStream(badHex), (cp, d) -> {}));

        byte[] badWidth = ("0041:" + "0".repeat(30) + "\n").getBytes(StandardCharsets.US_ASCII);
        assertThrows(IllegalArgumentException.class,
                () -> FastUnihex.readFromStream(new ByteArrayInputStream(badWidth), (cp, d) -> {}));

        byte[] badCp = ("041:" + "0".repeat(32) + "\n").getBytes(StandardCharsets.US_ASCII);
        assertThrows(IllegalArgumentException.class,
                () -> FastUnihex.readFromStream(new ByteArrayInputStream(badCp), (cp, d) -> {}));
    }
}
