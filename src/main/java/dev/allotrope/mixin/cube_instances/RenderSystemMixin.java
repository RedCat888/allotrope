package dev.allotrope.mixin.cube_instances;

import com.mojang.blaze3d.pipeline.PipelineCache;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.allotrope.render.instances.CubePipeline;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(RenderSystem.class)
public abstract class RenderSystemMixin {
    @Inject(method = "setCurrentPipelineCache", at = @At("RETURN"))
    private static void allotrope$install(PipelineCache next, CallbackInfoReturnable<PipelineCache> cir) {
        CubePipeline.install(next);
    }
}
