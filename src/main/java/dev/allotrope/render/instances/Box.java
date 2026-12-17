package dev.allotrope.render.instances;

import java.nio.ByteOrder;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryUtil;

/**
 * One validated, immutable cuboid packed into 112 bytes: origin P0 plus three transformed edge vectors
 * (EX, EY, EZ), 10 UV/flip floats, 3 packed axis normals, ABGR color, and overlay/light coordinates.
 * Layout must match {@link CubePipeline#FORMAT}.
 */
final class Box {
    private static final boolean LITTLE_ENDIAN = ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN;

    private final float x0, y0, z0;
    private final float sx, sy, sz;
    private final float a, b, c, d, e, f, g, h, i;
    private final float flipVal;
    private final long uv0, uv1, uv2, uv3, uv4;

    Box(float x0, float y0, float z0, float x1, float y1, float z1,
        float a, float b, float c, float d, float e, float f, float g, float h, float i, boolean flip) {
        this.x0 = x0;
        this.y0 = y0;
        this.z0 = z0;
        this.sx = x1 - x0;
        this.sy = y1 - y0;
        this.sz = z1 - z0;
        this.a = a;
        this.b = b;
        this.c = c;
        this.d = d;
        this.e = e;
        this.f = f;
        this.g = g;
        this.h = h;
        this.i = i;
        this.flipVal = flip ? 1.0f : 0.0f;
        this.uv0 = packFloats(a, b);
        this.uv1 = packFloats(c, d);
        this.uv2 = packFloats(e, f);
        this.uv3 = packFloats(g, h);
        this.uv4 = packFloats(i, this.flipVal);
    }

    private static long packFloats(float lo, float hi) {
        return (Float.floatToRawIntBits(lo) & 0xFFFFFFFFL) | ((long) Float.floatToRawIntBits(hi) << 32);
    }

    void write(long p, Matrix4f m, int nx, int ny, int nz, int color, long lights) {
        writeOffset(p, m, 0.0f, 0.0f, 0.0f, nx, ny, nz, color, lights);
    }

    void writeOffset(long p, Matrix4f m, float offX, float offY, float offZ, int nx, int ny, int nz, int color, long lights) {
        float m00 = m.m00(), m10 = m.m10(), m20 = m.m20(), m30 = m.m30();
        float m01 = m.m01(), m11 = m.m11(), m21 = m.m21(), m31 = m.m31();
        float m02 = m.m02(), m12 = m.m12(), m22 = m.m22(), m32 = m.m32();

        if (offX != 0.0f || offY != 0.0f || offZ != 0.0f) {
            // Exact JOML Matrix4f.translate(offX, offY, offZ) order for bit-exact parity.
            m30 = m00 * offX + m10 * offY + m20 * offZ + m30;
            m31 = m01 * offX + m11 * offY + m21 * offZ + m31;
            m32 = m02 * offX + m12 * offY + m22 * offZ + m32;
        }

        // Exact Sodium edge-traversal origin: x*x0 + (y*y0 + (z*z0 + t))
        float ox = m00 * x0 + (m10 * y0 + (m20 * z0 + m30));
        float oy = m01 * x0 + (m11 * y0 + (m21 * z0 + m31));
        float oz = m02 * x0 + (m12 * y0 + (m22 * z0 + m32));

        // 48-byte affine frame: P0, EX, EY, EZ (GPU reconstructs P0..P7 in identical X->Y->Z order)
        MemoryUtil.memPutFloat(p, ox);
        MemoryUtil.memPutFloat(p + 4, oy);
        MemoryUtil.memPutFloat(p + 8, oz);
        MemoryUtil.memPutFloat(p + 12, m00 * sx);
        MemoryUtil.memPutFloat(p + 16, m01 * sx);
        MemoryUtil.memPutFloat(p + 20, m02 * sx);
        MemoryUtil.memPutFloat(p + 24, m10 * sy);
        MemoryUtil.memPutFloat(p + 28, m11 * sy);
        MemoryUtil.memPutFloat(p + 32, m12 * sy);
        MemoryUtil.memPutFloat(p + 36, m20 * sz);
        MemoryUtil.memPutFloat(p + 40, m21 * sz);
        MemoryUtil.memPutFloat(p + 44, m22 * sz);

        if (LITTLE_ENDIAN) {
            MemoryUtil.memPutLong(p + 48, uv0);
            MemoryUtil.memPutLong(p + 56, uv1);
            MemoryUtil.memPutLong(p + 64, uv2);
            MemoryUtil.memPutLong(p + 72, uv3);
            MemoryUtil.memPutLong(p + 80, uv4);
            MemoryUtil.memPutLong(p + 88, (nx & 0xFFFFFFFFL) | ((long) ny << 32));
            MemoryUtil.memPutLong(p + 96, (nz & 0xFFFFFFFFL) | ((long) color << 32));
        } else {
            MemoryUtil.memPutFloat(p + 48, a);
            MemoryUtil.memPutFloat(p + 52, b);
            MemoryUtil.memPutFloat(p + 56, c);
            MemoryUtil.memPutFloat(p + 60, d);
            MemoryUtil.memPutFloat(p + 64, e);
            MemoryUtil.memPutFloat(p + 68, f);
            MemoryUtil.memPutFloat(p + 72, g);
            MemoryUtil.memPutFloat(p + 76, h);
            MemoryUtil.memPutFloat(p + 80, i);
            MemoryUtil.memPutFloat(p + 84, flipVal);
            MemoryUtil.memPutInt(p + 88, nx);
            MemoryUtil.memPutInt(p + 92, ny);
            MemoryUtil.memPutInt(p + 96, nz);
            MemoryUtil.memPutInt(p + 100, color);
        }
        MemoryUtil.memPutLong(p + 104, lights);
    }
}
