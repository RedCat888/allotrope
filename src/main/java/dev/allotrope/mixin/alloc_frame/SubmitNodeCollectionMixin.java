package dev.allotrope.mixin.alloc_frame;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.allotrope.render.FramePosePool;
import net.minecraft.client.renderer.SubmitNodeCollection;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Reuses frame-scoped {@link PoseStack.Pose} and {@link Matrix4f} snapshots from the parent
 * {@link net.minecraft.client.renderer.SubmitNodeStorage}'s {@link FramePosePool} instead of allocating fresh
 * matrices on every entity/block-entity/item submit.
 */
@Mixin(SubmitNodeCollection.class)
public abstract class SubmitNodeCollectionMixin implements FramePosePool.CollectionPoolHolder {
    @Unique
    private @Nullable FramePosePool allotrope$pool;

    @Override
    public void allotrope$setPosePool(FramePosePool pool) {
        this.allotrope$pool = pool;
    }

    @Redirect(
            method = {
                    "submitFlame",
                    "submitModel",
                    "submitCrumblingOverlay",
                    "submitBlockModel",
                    "submitBreakingBlockModel",
                    "submitShapeOutline",
                    "submitItem",
                    "submitCustomGeometry"
            },
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/PoseStack$Pose;copy()Lcom/mojang/blaze3d/vertex/PoseStack$Pose;")
    )
    private PoseStack.Pose allotrope$copyPose(PoseStack.Pose src) {
        FramePosePool pool = this.allotrope$pool;
        return pool != null ? pool.copyPose(src) : src.copy();
    }

    @Redirect(
            method = {
                    "submitShadow",
                    "submitNameTag",
                    "submitTextPart",
                    "submitLeash",
                    "submitMovingBlock"
            },
            at = @At(value = "NEW", target = "(Lorg/joml/Matrix4fc;)Lorg/joml/Matrix4f;")
    )
    private Matrix4f allotrope$copyMatrix(Matrix4fc src) {
        FramePosePool pool = this.allotrope$pool;
        return pool != null ? pool.copyMatrix4f(src) : new Matrix4f(src);
    }
}
