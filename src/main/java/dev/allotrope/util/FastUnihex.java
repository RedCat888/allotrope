package dev.allotrope.util;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import net.minecraft.client.gui.font.providers.UnihexProvider;

/**
 * Fast bulk-buffered parser for Unifont {@code .hex} files.
 *
 * <p>Vanilla {@link UnihexProvider#readFromStream} reads one byte at a time via virtual {@code InputStream.read()},
 * copies each byte into a {@code ByteArrayList}, and runs a 16-case switch per hex digit across ~70,000 glyphs at
 * startup. Reading in 64 KB chunks with a 256-entry lookup table and parsing straight out of the byte array produces
 * bit-identical {@link UnihexProvider.LineData} instances ~10-20x faster.
 */
public final class FastUnihex {
    private static final byte[] HEX_LUT = new byte[256];
    private static final int BUF_SIZE = 65536;

    static {
        Arrays.fill(HEX_LUT, (byte) -1);
        for (int c = '0'; c <= '9'; c++) {
            HEX_LUT[c] = (byte) (c - '0');
        }
        for (int c = 'A'; c <= 'F'; c++) {
            HEX_LUT[c] = (byte) (c - 'A' + 10);
        }
    }

    private FastUnihex() {
    }

    public static void readFromStream(InputStream input, UnihexProvider.ReaderOutput output) throws IOException {
        byte[] buf = new byte[BUF_SIZE];
        int pos = 0;
        int len = 0;
        boolean eof = false;
        int line = 0;

        while (true) {
            // Ensure at least one full line (max 6 + 1 + 128 + 1 = 136 bytes) is buffered if not at EOF.
            if (!eof && len - pos < 256) {
                int rem = len - pos;
                if (rem > 0 && pos > 0) {
                    System.arraycopy(buf, pos, buf, 0, rem);
                }
                pos = 0;
                len = rem;
                while (len < buf.length) {
                    int n = input.read(buf, len, buf.length - len);
                    if (n < 0) {
                        eof = true;
                        break;
                    }
                    len += n;
                    if (len >= 256) {
                        break;
                    }
                }
            }

            if (pos >= len) {
                return;
            }

            // Find ':' delimiter for codepoint.
            int cpStart = pos;
            int colon = -1;
            for (int i = cpStart; i < len; i++) {
                if (buf[i] == ':') {
                    colon = i;
                    break;
                }
            }
            if (colon < 0) {
                // Only valid if buffer had nothing left (already handled above); otherwise invalid entry.
                throw new IllegalArgumentException("Invalid entry at line " + line + ": expected 4, 5 or 6 hex digits followed by a colon");
            }
            int cpDigits = colon - cpStart;
            if (cpDigits < 4 || cpDigits > 6) {
                throw new IllegalArgumentException("Invalid entry at line " + line + ": expected 4, 5 or 6 hex digits followed by a colon");
            }
            int codepoint = 0;
            for (int i = cpStart; i < colon; i++) {
                codepoint = (codepoint << 4) | decodeHex(line, buf[i]);
            }

            int dataStart = colon + 1;
            int nl = -1;
            for (int i = dataStart; i < len; i++) {
                if (buf[i] == '\n') {
                    nl = i;
                    break;
                }
            }
            int dataEnd;
            if (nl >= 0) {
                dataEnd = nl;
                pos = nl + 1;
            } else if (eof) {
                dataEnd = len;
                pos = len;
            } else {
                // Line longer than remaining buffer (> ~250 chars) -> invalid data digit count.
                throw new IllegalArgumentException(
                        "Invalid entry at line " + line + ": expected hex number describing (8,16,24,32) x 16 bitmap, followed by a new line");
            }

            int dataDigits = dataEnd - dataStart;
            UnihexProvider.LineData contents = switch (dataDigits) {
                case 32 -> read8(line, buf, dataStart);
                case 64 -> read16(line, buf, dataStart);
                case 96 -> read24(line, buf, dataStart);
                case 128 -> read32(line, buf, dataStart);
                default -> throw new IllegalArgumentException(
                        "Invalid entry at line " + line + ": expected hex number describing (8,16,24,32) x 16 bitmap, followed by a new line");
            };
            output.accept(codepoint, contents);
            line++;
        }
    }

    private static int decodeHex(int line, byte b) {
        int v = HEX_LUT[b & 0xFF];
        if (v < 0) {
            throw new IllegalArgumentException("Invalid entry at line " + line + ": expected hex digit, got " + (char) b);
        }
        return v;
    }

    private static UnihexProvider.LineData read8(int line, byte[] buf, int off) {
        byte[] out = new byte[16];
        for (int i = 0; i < 16; i++) {
            int p = off + (i << 1);
            out[i] = (byte) ((decodeHex(line, buf[p]) << 4) | decodeHex(line, buf[p + 1]));
        }
        return new ByteData(out);
    }

    private static UnihexProvider.LineData read16(int line, byte[] buf, int off) {
        short[] out = new short[16];
        for (int i = 0; i < 16; i++) {
            int p = off + (i << 2);
            int v = (decodeHex(line, buf[p]) << 12)
                    | (decodeHex(line, buf[p + 1]) << 8)
                    | (decodeHex(line, buf[p + 2]) << 4)
                    | decodeHex(line, buf[p + 3]);
            out[i] = (short) v;
        }
        return new ShortData(out);
    }

    private static UnihexProvider.LineData read24(int line, byte[] buf, int off) {
        int[] out = new int[16];
        for (int i = 0; i < 16; i++) {
            int p = off + i * 6;
            int v = (decodeHex(line, buf[p]) << 20)
                    | (decodeHex(line, buf[p + 1]) << 16)
                    | (decodeHex(line, buf[p + 2]) << 12)
                    | (decodeHex(line, buf[p + 3]) << 8)
                    | (decodeHex(line, buf[p + 4]) << 4)
                    | decodeHex(line, buf[p + 5]);
            out[i] = v << 8;
        }
        return new IntData(out, 24);
    }

    private static UnihexProvider.LineData read32(int line, byte[] buf, int off) {
        int[] out = new int[16];
        for (int i = 0; i < 16; i++) {
            int p = off + (i << 3);
            int v = (decodeHex(line, buf[p]) << 28)
                    | (decodeHex(line, buf[p + 1]) << 24)
                    | (decodeHex(line, buf[p + 2]) << 20)
                    | (decodeHex(line, buf[p + 3]) << 16)
                    | (decodeHex(line, buf[p + 4]) << 12)
                    | (decodeHex(line, buf[p + 5]) << 8)
                    | (decodeHex(line, buf[p + 6]) << 4)
                    | decodeHex(line, buf[p + 7]);
            out[i] = v;
        }
        return new IntData(out, 32);
    }

    private record ByteData(byte[] contents) implements UnihexProvider.LineData {
        @Override
        public int line(int index) {
            return this.contents[index] << 24;
        }

        @Override
        public int bitWidth() {
            return 8;
        }
    }

    private record ShortData(short[] contents) implements UnihexProvider.LineData {
        @Override
        public int line(int index) {
            return this.contents[index] << 16;
        }

        @Override
        public int bitWidth() {
            return 16;
        }
    }

    private record IntData(int[] contents, int bitWidth) implements UnihexProvider.LineData {
        @Override
        public int line(int index) {
            return this.contents[index];
        }
    }
}
