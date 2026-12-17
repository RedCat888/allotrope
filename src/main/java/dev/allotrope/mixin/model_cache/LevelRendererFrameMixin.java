package dev.allotrope.mixin.model_cache;

import dev.allotrope.render.ItemQuadCache;
import dev.allotrope.render.ModelCache;
import dev.allotrope.render.instances.CubeCache;
import dev.allotrope.render.instances.ParallelCubeBatch;
import dev.allotrope.render.instances.ParallelEntityPipeline;
import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderer.class)
public abstract class LevelRendererFrameMixin {
    @Inject(method = "render", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher;prepareFrame(Lnet/minecraft/client/renderer/SubmitNodeStorage;)Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher$PreparedFrame;"))
    private void allotrope$endFrame(CallbackInfo ci) {
        ModelCache.endFrame();
        ItemQuadCache.endFrame();
        CubeCache.endFrame();
        ParallelCubeBatch.endFrame();
        ParallelEntityPipeline.endFrame();
    }
}
