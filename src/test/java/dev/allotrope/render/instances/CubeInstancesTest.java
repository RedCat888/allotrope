package dev.allotrope.render.instances;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

class CubeInstancesTest {
    @Test
    void boxWriteMatchesReferenceOnSodiumAndVanillaPaths() {
        Box box = new Box(-0.25f, 0.125f, -0.5f, 0.75f, 1.375f, 0.25f,
                0.0625f, 0.125f, 0.25f, 0.375f, 0.5f, 0.625f, 0.1f, 0.2f, 0.4f, true);
        Matrix4f m = new Matrix4f()
                .translate(1.25f, -2.5f, 3.75f)
                .rotateZYX(0.35f, -0.7f, 0.2f)
                .scale(1.1f, 0.9f, 1.05f);
        Vector3f scratch = new Vector3f();
        int nx = 0x007F0001;
        int ny = 0x00007F02;
        int nz = 0x0001027F;
        int color = 0xFF112233;
        long lights = 0x00F000F0_000A0000L;

        long buf = MemoryUtil.nmemAlloc(InstanceLimits.STRIDE);
        try {
            // Verify Sodium edge-traversal rounding and sequential tail layout
            box.write(buf, m, scratch, true, nx, ny, nz, color, lights);
            float[] expectedSodium = referenceSodiumCorners(-0.25f, 0.125f, -0.5f, 0.75f, 1.375f, 0.25f, m);
            for (int i = 0; i < 24; i++) {
                assertEquals(Float.floatToRawIntBits(expectedSodium[i]),
                        Float.floatToRawIntBits(MemoryUtil.memGetFloat(buf + i * 4L)),
                        "Sodium corner float mismatch at index " + i);
            }
            assertTail(buf, nx, ny, nz, color, lights);

            // Verify Vanilla transformPosition path
            box.write(buf, m, scratch, false, nx, ny, nz, color, lights);
            for (int n = 0; n < 8; n++) {
                m.transformPosition((n & 1) == 0 ? -0.25f : 0.75f,
                        (n & 2) == 0 ? 0.125f : 1.375f,
                        (n & 4) == 0 ? -0.5f : 0.25f, scratch);
                long q = buf + n * 12L;
                assertEquals(Float.floatToRawIntBits(scratch.x), Float.floatToRawIntBits(MemoryUtil.memGetFloat(q)));
                assertEquals(Float.floatToRawIntBits(scratch.y), Float.floatToRawIntBits(MemoryUtil.memGetFloat(q + 4)));
                assertEquals(Float.floatToRawIntBits(scratch.z), Float.floatToRawIntBits(MemoryUtil.memGetFloat(q + 8)));
            }
            assertTail(buf, nx, ny, nz, color, lights);
        } finally {
            MemoryUtil.nmemFree(buf);
        }
    }

    private static void assertTail(long buf, int nx, int ny, int nz, int color, long lights) {
        float[] uvs = {0.0625f, 0.125f, 0.25f, 0.375f, 0.5f, 0.625f, 0.1f, 0.2f, 0.4f, 1.0f};
        for (int i = 0; i < uvs.length; i++) {
            assertEquals(uvs[i], MemoryUtil.memGetFloat(buf + 96 + i * 4L));
        }
        assertEquals(nx, MemoryUtil.memGetInt(buf + 136));
        assertEquals(ny, MemoryUtil.memGetInt(buf + 140));
        assertEquals(nz, MemoryUtil.memGetInt(buf + 144));
        assertEquals(color, MemoryUtil.memGetInt(buf + 148));
        assertEquals(lights, MemoryUtil.memGetLong(buf + 152));
    }

    private static float[] referenceSodiumCorners(float x0, float y0, float z0, float x1, float y1, float z1, Matrix4f m) {
        float[] out = new float[24];
        fillAxis(out, 0, x0, y0, z0, x1, y1, z1, m.m00(), m.m10(), m.m20(), m.m30());
        fillAxis(out, 1, x0, y0, z0, x1, y1, z1, m.m01(), m.m11(), m.m21(), m.m31());
        fillAxis(out, 2, x0, y0, z0, x1, y1, z1, m.m02(), m.m12(), m.m22(), m.m32());
        return out;
    }

    private static void fillAxis(float[] out, int axis, float x0, float y0, float z0, float x1, float y1, float z1,
                                 float x, float y, float z, float t) {
        float origin = x * x0 + (y * y0 + (z * z0 + t));
        float dx = x * (x1 - x0), dy = y * (y1 - y0), dz = z * (z1 - z0);
        float alongX = origin + dx;
        out[axis] = origin;
        out[3 + axis] = alongX;
        out[6 + axis] = origin + dy;
        out[9 + axis] = alongX + dy;
        out[12 + axis] = origin + dz;
        out[15 + axis] = alongX + dz;
        out[18 + axis] = origin + dy + dz;
        out[21 + axis] = alongX + dy + dz;
    }

    @Test
    void instanceLimitsRejectsOutOfBoundsDraws() {
        assertTrue(InstanceLimits.fits(0, 10, 10, 1600, 2, 72));
        assertTrue(InstanceLimits.fits(5, 10, 10, 2400, 4, 144));
        assertFalse(InstanceLimits.fits(-1, 10, 10, 2400, 2, 72));
        assertFalse(InstanceLimits.fits(0, 9, 10, 2400, 2, 72));
        assertFalse(InstanceLimits.fits(0, 0, 0, 2400, 2, 72));
        assertFalse(InstanceLimits.fits(0, InstanceLimits.MAX_BOXES + 1, InstanceLimits.MAX_BOXES + 1,
                (long) (InstanceLimits.MAX_BOXES + 1) * InstanceLimits.STRIDE, 2, 72));
        assertFalse(InstanceLimits.fits(1, 10, 10, 1600, 2, 72));
        assertFalse(InstanceLimits.fits(0, 10, 10, 1600, 2, 70));
        assertFalse(InstanceLimits.fits(0, 10, 10, 1600, 3, 144));
    }

    @Test
    void boxShaderRejectsUnrecognizedSources() {
        assertNull(BoxShader.specialize(null, true));
        assertNull(BoxShader.specialize("void main() {}", false));
    }
}
