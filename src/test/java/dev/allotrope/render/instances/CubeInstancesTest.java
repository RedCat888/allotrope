package dev.allotrope.render.instances;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

class CubeInstancesTest {
    @Test
    void boxWriteMatchesSodiumEdgeTraversalExactly() {
        float x0 = -0.25f, y0 = 0.125f, z0 = -0.5f;
        float x1 = 0.75f, y1 = 1.375f, z1 = 0.25f;
        Box box = new Box(x0, y0, z0, x1, y1, z1,
                0.0625f, 0.125f, 0.25f, 0.375f, 0.5f, 0.625f, 0.1f, 0.2f, 0.4f, true);
        Matrix4f m = new Matrix4f()
                .translate(1.25f, -2.5f, 3.75f)
                .rotateZYX(0.35f, -0.7f, 0.2f)
                .scale(1.1f, 0.9f, 1.05f);
        int nx = 0x007F0001;
        int ny = 0x00007F02;
        int nz = 0x0001027F;
        int color = 0xFF112233;
        long lights = 0x00F000F0_000A0000L;

        long buf = MemoryUtil.nmemAlloc(InstanceLimits.STRIDE);
        try {
            box.write(buf, m, nx, ny, nz, color, lights);

            // Reconstruct all 8 corners using the exact GLSL decode order: ((P0 + EX) + EY) + EZ
            float px = MemoryUtil.memGetFloat(buf);
            float py = MemoryUtil.memGetFloat(buf + 4);
            float pz = MemoryUtil.memGetFloat(buf + 8);
            float exx = MemoryUtil.memGetFloat(buf + 12);
            float exy = MemoryUtil.memGetFloat(buf + 16);
            float exz = MemoryUtil.memGetFloat(buf + 20);
            float eyx = MemoryUtil.memGetFloat(buf + 24);
            float eyy = MemoryUtil.memGetFloat(buf + 28);
            float eyz = MemoryUtil.memGetFloat(buf + 32);
            float ezx = MemoryUtil.memGetFloat(buf + 36);
            float ezy = MemoryUtil.memGetFloat(buf + 40);
            float ezz = MemoryUtil.memGetFloat(buf + 44);

            float[] expected = referenceSodiumCorners(x0, y0, z0, x1, y1, z1, m);
            for (int c = 0; c < 8; c++) {
                float cx = px, cy = py, cz = pz;
                if ((c & 1) != 0) { cx += exx; cy += exy; cz += exz; }
                if ((c & 2) != 0) { cx += eyx; cy += eyy; cz += eyz; }
                if ((c & 4) != 0) { cx += ezx; cy += ezy; cz += ezz; }
                assertEquals(Float.floatToRawIntBits(expected[c * 3]), Float.floatToRawIntBits(cx), "x corner " + c);
                assertEquals(Float.floatToRawIntBits(expected[c * 3 + 1]), Float.floatToRawIntBits(cy), "y corner " + c);
                assertEquals(Float.floatToRawIntBits(expected[c * 3 + 2]), Float.floatToRawIntBits(cz), "z corner " + c);
            }

            float[] uvs = {0.0625f, 0.125f, 0.25f, 0.375f, 0.5f, 0.625f, 0.1f, 0.2f, 0.4f, 1.0f};
            for (int i = 0; i < uvs.length; i++) {
                assertEquals(uvs[i], MemoryUtil.memGetFloat(buf + 48 + i * 4L));
            }
            assertEquals(nx, MemoryUtil.memGetInt(buf + 88));
            assertEquals(ny, MemoryUtil.memGetInt(buf + 92));
            assertEquals(nz, MemoryUtil.memGetInt(buf + 96));
            assertEquals(color, MemoryUtil.memGetInt(buf + 100));
            assertEquals(lights, MemoryUtil.memGetLong(buf + 104));
        } finally {
            MemoryUtil.nmemFree(buf);
        }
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
        assertEquals(112, InstanceLimits.STRIDE);
        assertTrue(InstanceLimits.fits(0, 10, 10, 1120, 2, 72));
        assertTrue(InstanceLimits.fits(5, 10, 10, 1680, 4, 144));
        assertFalse(InstanceLimits.fits(-1, 10, 10, 1680, 2, 72));
        assertFalse(InstanceLimits.fits(0, 9, 10, 1680, 2, 72));
        assertFalse(InstanceLimits.fits(0, 0, 0, 1680, 2, 72));
        assertFalse(InstanceLimits.fits(0, InstanceLimits.MAX_BOXES + 1, InstanceLimits.MAX_BOXES + 1,
                (long) (InstanceLimits.MAX_BOXES + 1) * InstanceLimits.STRIDE, 2, 72));
        assertFalse(InstanceLimits.fits(1, 10, 10, 1120, 2, 72));
        assertFalse(InstanceLimits.fits(0, 10, 10, 1120, 2, 70));
        assertFalse(InstanceLimits.fits(0, 10, 10, 1120, 3, 144));
    }

    @Test
    void boxShaderRejectsUnrecognizedSources() {
        assertNull(BoxShader.specialize(null, true));
        assertNull(BoxShader.specialize("void main() {}", false));
    }
}
