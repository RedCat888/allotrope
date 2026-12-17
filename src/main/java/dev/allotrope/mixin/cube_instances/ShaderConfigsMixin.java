package dev.allotrope.mixin.cube_instances;

import com.mojang.blaze3d.pipeline.ShaderSource;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import dev.allotrope.render.instances.CubePipeline;
import net.minecraft.client.renderer.ShaderManager;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ShaderManager.Configs.class)
public abstract class ShaderConfigsMixin {
    @Inject(method = "getShader", at = @At("HEAD"), cancellable = true)
    private void allotrope$specialize(Identifier id, ShaderType type, CallbackInfoReturnable<String> cir) {
        if (type == ShaderType.VERTEX && CubePipeline.SHADER.equals(id)) {
            cir.setReturnValue(CubePipeline.specialize((ShaderSource) this));
        }
    }
}
