package dev.allotrope.mixin.parallel_entities;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.allotrope.render.instances.ParallelEntityPipeline;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Stage 2: runs {@code EntityRenderer.submit} and single-pass 112-byte cuboid emission on workers. */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererSubmitParallelMixin {
    @Shadow @Final private EntityRenderDispatcher entityRenderDispatcher;

    @Inject(method = "submitEntities", at = @At("HEAD"), cancellable = true)
    private void allotrope$parallelSubmitEntities(
            PoseStack poseStack, LevelRenderState levelRenderState, SubmitNodeCollector collector, CallbackInfo ci
    ) {
        if (ParallelEntityPipeline.submitEntities(this.entityRenderDispatcher, poseStack, levelRenderState, collector)) {
            ci.cancel();
        }
    }
}
