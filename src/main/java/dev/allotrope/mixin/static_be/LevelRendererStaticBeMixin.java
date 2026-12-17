package dev.allotrope.mixin.static_be;

import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import dev.allotrope.render.staticbe.StaticBeRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Prepares DynamicTransforms, executes GPU-resident static BE draws in the solid pass, and retires old buffers. */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererStaticBeMixin {
    @Inject(method = "render", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher;prepareFrame(Lnet/minecraft/client/renderer/SubmitNodeStorage;)Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher$PreparedFrame;"))
    private void allotrope$prepareStaticBe(
            GraphicsResourceAllocator resourceAllocator,
            boolean renderOutline,
            CameraRenderState cameraState,
            GpuBufferSlice fogBuffer,
            boolean consistentDepthRequired,
            CallbackInfo ci
    ) {
        StaticBeRenderer.prepareDraws(cameraState);
    }

    @Inject(method = "executeSolid", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher$PreparedFrame;executeSolid(Lcom/mojang/renderpearl/api/commands/RenderPass;)V"))
    private void allotrope$executeStaticBe(
            ChunkSectionsToRender chunkSectionsToRender,
            ChunkSectionsToRender.@Nullable ImprovedFogTextures improvedFogTextures,
            FeatureRenderDispatcher.PreparedFrame featureFrame,
            RenderPass renderPass,
            boolean hasWaterMask,
            CallbackInfo ci
    ) {
        StaticBeRenderer.executeSolid(renderPass);
    }

    @Inject(method = "render", at = @At("RETURN"))
    private void allotrope$endStaticBeFrame(CallbackInfo ci) {
        StaticBeRenderer.endFrame();
    }

    @Inject(method = "close", at = @At("HEAD"))
    private void allotrope$closeStaticBe(CallbackInfo ci) {
        StaticBeRenderer.close();
    }
}
