package dev.allotrope.render;

import java.util.Random;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

final class QuadParticleMathTest {
    @Test
    void quaternionBasisMatchesJomlRotateOnAllFourCorners() {
        Random rng = new Random(12345L);
        float[][] corners = {{1f, -1f}, {1f, 1f}, {-1f, 1f}, {-1f, -1f}};
        Vector3f v = new Vector3f();
        for (int t = 0; t < 200; t++) {
            Quaternionf q = new Quaternionf()
                    .rotationYXZ(rng.nextFloat() * 6.283f, rng.nextFloat() * 3.14f - 1.57f, rng.nextFloat() * 6.283f);
            float qx = q.x, qy = q.y, qz = q.z, qw = q.w;
            float xx = qx * qx, yy = qy * qy, zz = qz * qz, ww = qw * qw;
            float xy = qx * qy, xz = qx * qz, yz = qy * qz;
            float xw = qx * qw, yw = qy * qw, zw = qz * qw;
            float rx = ww + xx - yy - zz;
            float ry = 2.0f * (xy + zw);
            float rz = 2.0f * (xz - yw);
            float ux = 2.0f * (xy - zw);
            float uy = ww - xx + yy - zz;
            float uz = 2.0f * (yz + xw);

            float cx = rng.nextFloat() * 20f - 10f;
            float cy = rng.nextFloat() * 20f - 10f;
            float cz = rng.nextFloat() * 20f - 10f;
            float s = 0.05f + rng.nextFloat() * 2.0f;

            for (float[] c : corners) {
                v.set(c[0], c[1], 0.0f).rotate(q).mul(s).add(cx, cy, cz);
                float gx = cx + (rx * c[0] + ux * c[1]) * s;
                float gy = cy + (ry * c[0] + uy * c[1]) * s;
                float gz = cz + (rz * c[0] + uz * c[1]) * s;
                assertEquals(v.x, gx, 1e-5f);
                assertEquals(v.y, gy, 1e-5f);
                assertEquals(v.z, gz, 1e-5f);
            }
        }
    }
}
