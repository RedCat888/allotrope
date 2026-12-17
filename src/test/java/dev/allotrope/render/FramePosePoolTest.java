package dev.allotrope.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.Random;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

final class FramePosePoolTest {
    @Test
    void reusesPosesAndMatricesAcrossResets() {
        FramePosePool pool = new FramePosePool();
        PoseStack stack = new PoseStack();
        stack.translate(1.5f, 2.5f, -3.5f);

        PoseStack.Pose a = pool.copyPose(stack.last());
        stack.translate(10f, 0f, 0f);
        PoseStack.Pose b = pool.copyPose(stack.last());

        assertNotSame(a, b);
        assertEquals(1.5f, a.pose().m30());
        assertEquals(11.5f, b.pose().m30());

        // Grow beyond initial capacity (256)
        for (int i = 0; i < 300; i++) {
            pool.copyPose(stack.last());
        }

        Matrix4f m1 = pool.copyMatrix4f(a.pose());
        Matrix4f m2 = pool.copyMatrix4f(b.pose());
        assertNotSame(m1, m2);
        assertEquals(1.5f, m1.m30());
        assertEquals(11.5f, m2.m30());

        pool.reset();

        PoseStack.Pose a2 = pool.copyPose(stack.last());
        assertSame(a, a2);
        assertEquals(11.5f, a2.pose().m30());

        Matrix4f m1Reused = pool.copyMatrix4f(b.pose());
        assertSame(m1, m1Reused);
        assertEquals(11.5f, m1Reused.m30());
    }

    @Test
    void normalMatrixFmaMatchesJomlBitForBit() {
        Random rng = new Random(0x517CC1B727220A95L);
        for (int iter = 0; iter < 1000; iter++) {
            Matrix3f expected = new Matrix3f(
                    rng.nextFloat(-5f, 5f), rng.nextFloat(-5f, 5f), rng.nextFloat(-5f, 5f),
                    rng.nextFloat(-5f, 5f), rng.nextFloat(-5f, 5f), rng.nextFloat(-5f, 5f),
                    rng.nextFloat(-5f, 5f), rng.nextFloat(-5f, 5f), rng.nextFloat(-5f, 5f));
            Matrix3f actual = new Matrix3f(expected);

            Matrix4f m = new Matrix4f(
                    rng.nextFloat(-5f, 5f), rng.nextFloat(-5f, 5f), rng.nextFloat(-5f, 5f), 0f,
                    rng.nextFloat(-5f, 5f), rng.nextFloat(-5f, 5f), rng.nextFloat(-5f, 5f), 0f,
                    rng.nextFloat(-5f, 5f), rng.nextFloat(-5f, 5f), rng.nextFloat(-5f, 5f), 0f,
                    rng.nextFloat(-5f, 5f), rng.nextFloat(-5f, 5f), rng.nextFloat(-5f, 5f), 1f);

            expected.mul(new Matrix3f(m));

            float n00 = actual.m00(), n01 = actual.m01(), n02 = actual.m02();
            float n10 = actual.m10(), n11 = actual.m11(), n12 = actual.m12();
            float n20 = actual.m20(), n21 = actual.m21(), n22 = actual.m22();
            float r00 = m.m00(), r01 = m.m01(), r02 = m.m02();
            float r10 = m.m10(), r11 = m.m11(), r12 = m.m12();
            float r20 = m.m20(), r21 = m.m21(), r22 = m.m22();
            actual.set(
                    org.joml.Math.fma(n00, r00, org.joml.Math.fma(n10, r01, n20 * r02)),
                    org.joml.Math.fma(n01, r00, org.joml.Math.fma(n11, r01, n21 * r02)),
                    org.joml.Math.fma(n02, r00, org.joml.Math.fma(n12, r01, n22 * r02)),
                    org.joml.Math.fma(n00, r10, org.joml.Math.fma(n10, r11, n20 * r12)),
                    org.joml.Math.fma(n01, r10, org.joml.Math.fma(n11, r11, n21 * r12)),
                    org.joml.Math.fma(n02, r10, org.joml.Math.fma(n12, r11, n22 * r12)),
                    org.joml.Math.fma(n00, r20, org.joml.Math.fma(n10, r21, n20 * r22)),
                    org.joml.Math.fma(n01, r20, org.joml.Math.fma(n11, r21, n21 * r22)),
                    org.joml.Math.fma(n02, r20, org.joml.Math.fma(n12, r21, n22 * r22)));

            assertEquals(Float.floatToRawIntBits(expected.m00()), Float.floatToRawIntBits(actual.m00()));
            assertEquals(Float.floatToRawIntBits(expected.m01()), Float.floatToRawIntBits(actual.m01()));
            assertEquals(Float.floatToRawIntBits(expected.m02()), Float.floatToRawIntBits(actual.m02()));
            assertEquals(Float.floatToRawIntBits(expected.m10()), Float.floatToRawIntBits(actual.m10()));
            assertEquals(Float.floatToRawIntBits(expected.m11()), Float.floatToRawIntBits(actual.m11()));
            assertEquals(Float.floatToRawIntBits(expected.m12()), Float.floatToRawIntBits(actual.m12()));
            assertEquals(Float.floatToRawIntBits(expected.m20()), Float.floatToRawIntBits(actual.m20()));
            assertEquals(Float.floatToRawIntBits(expected.m21()), Float.floatToRawIntBits(actual.m21()));
            assertEquals(Float.floatToRawIntBits(expected.m22()), Float.floatToRawIntBits(actual.m22()));
        }
    }
}
