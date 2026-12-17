package dev.allotrope.mixin.cube_instances;

import com.mojang.renderpearl.api.commands.RenderPass;
import dev.allotrope.render.instances.CubeBatch;
import net.minecraft.client.renderer.StagedVertexBuffer;
import net.minecraft.client.renderer.rendertype.PreparedRenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PreparedRenderType.class)
public abstract class PreparedRenderTypeMixin {
    @Inject(method = "drawFromBuffer", at = @At("HEAD"), cancellable = true)
    private void allotrope$draw(StagedVertexBuffer.ExecuteInfo info, RenderPass pass, CallbackInfo ci) {
        PreparedRenderType type = (PreparedRenderType) (Object) this;
        if (type.pipelineProvider() instanceof CubeBatch boxes) {
            boxes.execute(type, info, pass);
            ci.cancel();
        }
    }
}
