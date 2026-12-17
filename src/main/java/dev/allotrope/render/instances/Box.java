package dev.allotrope.render.instances;

import java.nio.ByteOrder;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryUtil;

/** One validated, immutable cuboid. The packed record order must match CubePipeline.FORMAT. */
final class Box {
    private static final boolean LITTLE_ENDIAN = ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN;

    private final float x0, y0, z0, x1, y1, z1;
    private final float sx, sy, sz;
    private final float a, b, c, d, e, f, g, h, i;
    private final float flipVal;
    private final long uv0, uv1, uv2, uv3, uv4;

    Box(float x0, float y0, float z0, float x1, float y1, float z1,
        float a, float b, float c, float d, float e, float f, float g, float h, float i, boolean flip) {
        this.x0 = x0;
        this.y0 = y0;
        this.z0 = z0;
        this.x1 = x1;
        this.y1 = y1;
        this.z1 = z1;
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

    void write(long p, Matrix4f m, Vector3f v, boolean sodium, int nx, int ny, int nz, int color, long lights) {
        if (sodium) {
            // Sodium traverses the three transformed edges in X,Y,Z order. Preserve exact float rounding
            // while writing all 8 corners sequentially for write-combining cache behavior.
            float m00 = m.m00(), m10 = m.m10(), m20 = m.m20(), m30 = m.m30();
            float m01 = m.m01(), m11 = m.m11(), m21 = m.m21(), m31 = m.m31();
            float m02 = m.m02(), m12 = m.m12(), m22 = m.m22(), m32 = m.m32();

            float ox = m00 * x0 + (m10 * y0 + (m20 * z0 + m30));
            float oy = m01 * x0 + (m11 * y0 + (m21 * z0 + m31));
            float oz = m02 * x0 + (m12 * y0 + (m22 * z0 + m32));

            float dxx = m00 * sx, dyx = m10 * sy, dzx = m20 * sz;
            float dxy = m01 * sx, dyy = m11 * sy, dzy = m21 * sz;
            float dxz = m02 * sx, dyz = m12 * sy, dzz = m22 * sz;

            float ax = ox + dxx, ay = oy + dxy, az = oz + dxz;
            float oydx = ox + dyx, oydy = oy + dyy, oydz = oz + dyz;
            float aydx = ax + dyx, aydy = ay + dyy, aydz = az + dyz;

            MemoryUtil.memPutFloat(p, ox);
            MemoryUtil.memPutFloat(p + 4, oy);
            MemoryUtil.memPutFloat(p + 8, oz);
            MemoryUtil.memPutFloat(p + 12, ax);
            MemoryUtil.memPutFloat(p + 16, ay);
            MemoryUtil.memPutFloat(p + 20, az);
            MemoryUtil.memPutFloat(p + 24, oydx);
            MemoryUtil.memPutFloat(p + 28, oydy);
            MemoryUtil.memPutFloat(p + 32, oydz);
            MemoryUtil.memPutFloat(p + 36, aydx);
            MemoryUtil.memPutFloat(p + 40, aydy);
            MemoryUtil.memPutFloat(p + 44, aydz);
            MemoryUtil.memPutFloat(p + 48, ox + dzx);
            MemoryUtil.memPutFloat(p + 52, oy + dzy);
            MemoryUtil.memPutFloat(p + 56, oz + dzz);
            MemoryUtil.memPutFloat(p + 60, ax + dzx);
            MemoryUtil.memPutFloat(p + 64, ay + dzy);
            MemoryUtil.memPutFloat(p + 68, az + dzz);
            MemoryUtil.memPutFloat(p + 72, oydx + dzx);
            MemoryUtil.memPutFloat(p + 76, oydy + dzy);
            MemoryUtil.memPutFloat(p + 80, oydz + dzz);
            MemoryUtil.memPutFloat(p + 84, aydx + dzx);
            MemoryUtil.memPutFloat(p + 88, aydy + dzy);
            MemoryUtil.memPutFloat(p + 92, aydz + dzz);
        } else {
            for (int n = 0; n < 8; n++) {
                m.transformPosition((n & 1) == 0 ? x0 : x1, (n & 2) == 0 ? y0 : y1, (n & 4) == 0 ? z0 : z1, v);
                long q = p + n * 12L;
                MemoryUtil.memPutFloat(q, v.x);
                MemoryUtil.memPutFloat(q + 4, v.y);
                MemoryUtil.memPutFloat(q + 8, v.z);
            }
        }
        if (LITTLE_ENDIAN) {
            MemoryUtil.memPutLong(p + 96, uv0);
            MemoryUtil.memPutLong(p + 104, uv1);
            MemoryUtil.memPutLong(p + 112, uv2);
            MemoryUtil.memPutLong(p + 120, uv3);
            MemoryUtil.memPutLong(p + 128, uv4);
            MemoryUtil.memPutLong(p + 136, (nx & 0xFFFFFFFFL) | ((long) ny << 32));
            MemoryUtil.memPutLong(p + 144, (nz & 0xFFFFFFFFL) | ((long) color << 32));
        } else {
            MemoryUtil.memPutFloat(p + 96, a);
            MemoryUtil.memPutFloat(p + 100, b);
            MemoryUtil.memPutFloat(p + 104, c);
            MemoryUtil.memPutFloat(p + 108, d);
            MemoryUtil.memPutFloat(p + 112, e);
            MemoryUtil.memPutFloat(p + 116, f);
            MemoryUtil.memPutFloat(p + 120, g);
            MemoryUtil.memPutFloat(p + 124, h);
            MemoryUtil.memPutFloat(p + 128, i);
            MemoryUtil.memPutFloat(p + 132, flipVal);
            MemoryUtil.memPutInt(p + 136, nx);
            MemoryUtil.memPutInt(p + 140, ny);
            MemoryUtil.memPutInt(p + 144, nz);
            MemoryUtil.memPutInt(p + 148, color);
        }
        MemoryUtil.memPutLong(p + 152, lights);
    }
}
