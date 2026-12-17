package dev.allotrope.mixin.alloc_frame;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.MatrixUtil;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Eliminates the per-call {@code new Matrix3f(matrix)} allocation in {@link PoseStack.Pose#mulPose(Matrix4fc)}.
 * Uses the exact {@link org.joml.Math#fma(float, float, float)} sequence from JOML's {@code Matrix3f.mul(Matrix3fc)}
 * for bit-for-bit identical results.
 */
@Mixin(PoseStack.Pose.class)
public abstract class PoseMulMixin {
    @Shadow
    @Final
    private Matrix4f pose;

    @Shadow
    @Final
    private Matrix3f normal;

    @Shadow
    protected abstract void computeNormalMatrix();

    @Inject(method = "mulPose(Lorg/joml/Matrix4fc;)V", at = @At("HEAD"), cancellable = true)
    private void allotrope$mulPoseNoAlloc(Matrix4fc matrix, CallbackInfo ci) {
        this.pose.mul(matrix);
        if (!MatrixUtil.isPureTranslation(matrix)) {
            if (MatrixUtil.checkPropertyRaw(matrix, 16)) {
                Matrix3f n = this.normal;
                float n00 = n.m00(), n01 = n.m01(), n02 = n.m02();
                float n10 = n.m10(), n11 = n.m11(), n12 = n.m12();
                float n20 = n.m20(), n21 = n.m21(), n22 = n.m22();
                float r00 = matrix.m00(), r01 = matrix.m01(), r02 = matrix.m02();
                float r10 = matrix.m10(), r11 = matrix.m11(), r12 = matrix.m12();
                float r20 = matrix.m20(), r21 = matrix.m21(), r22 = matrix.m22();
                float nm00 = org.joml.Math.fma(n00, r00, org.joml.Math.fma(n10, r01, n20 * r02));
                float nm01 = org.joml.Math.fma(n01, r00, org.joml.Math.fma(n11, r01, n21 * r02));
                float nm02 = org.joml.Math.fma(n02, r00, org.joml.Math.fma(n12, r01, n22 * r02));
                float nm10 = org.joml.Math.fma(n00, r10, org.joml.Math.fma(n10, r11, n20 * r12));
                float nm11 = org.joml.Math.fma(n01, r10, org.joml.Math.fma(n11, r11, n21 * r12));
                float nm12 = org.joml.Math.fma(n02, r10, org.joml.Math.fma(n12, r11, n22 * r12));
                float nm20 = org.joml.Math.fma(n00, r20, org.joml.Math.fma(n10, r21, n20 * r22));
                float nm21 = org.joml.Math.fma(n01, r20, org.joml.Math.fma(n11, r21, n21 * r22));
                float nm22 = org.joml.Math.fma(n02, r20, org.joml.Math.fma(n12, r21, n22 * r22));
                n.set(nm00, nm01, nm02, nm10, nm11, nm12, nm20, nm21, nm22);
            } else {
                this.computeNormalMatrix();
            }
        }
        ci.cancel();
    }
}
