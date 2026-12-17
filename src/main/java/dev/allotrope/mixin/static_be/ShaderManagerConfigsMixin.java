package dev.allotrope.mixin.static_be;

import com.mojang.renderpearl.api.pipeline.ShaderType;
import dev.allotrope.render.staticbe.StaticBePipelines;
import net.minecraft.client.renderer.ShaderManager;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Supplies Allotrope's bundled GLSL shaders directly so they work with or without Fabric API's resource loader. */
@Mixin(ShaderManager.Configs.class)
public abstract class ShaderManagerConfigsMixin {
    @Inject(method = "getShader", at = @At("HEAD"), cancellable = true)
    private void allotrope$getShader(Identifier id, ShaderType type, CallbackInfoReturnable<String> cir) {
        String source = StaticBePipelines.getShaderSource(id, type);
        if (source != null) {
            cir.setReturnValue(source);
        }
    }
}
