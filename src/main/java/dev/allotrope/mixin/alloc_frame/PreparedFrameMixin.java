package dev.allotrope.mixin.alloc_frame;

import dev.allotrope.render.FramePosePool;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Resets the owning {@link SubmitNodeStorage}'s {@link FramePosePool} once {@link FeatureRenderDispatcher.PreparedFrame}
 * finishes executing and clears {@code allSubmits}.
 */
@Mixin(FeatureRenderDispatcher.PreparedFrame.class)
public abstract class PreparedFrameMixin {
    @Shadow
    private @Nullable SubmitNodeStorage submitNodeStorage;

    @Inject(method = "close", at = @At("HEAD"))
    private void allotrope$resetPosePool(CallbackInfo ci) {
        SubmitNodeStorage storage = this.submitNodeStorage;
        if (storage instanceof FramePosePool.StoragePoolHolder holder) {
            holder.allotrope$posePool().reset();
        }
    }
}
