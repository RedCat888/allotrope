package dev.allotrope.mixin.model_cache;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.allotrope.render.ModelCache;
import net.minecraft.client.model.Model;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Routes model emission through {@link ModelCache}. */
@Mixin(ModelFeatureRenderer.class)
public abstract class ModelFeatureRendererCacheMixin {
    @Inject(method = "prepareModel", at = @At("HEAD"))
    private void allotrope$submit(ModelFeatureRenderer.Submit<?> submit, CallbackInfo ci) {
        ModelCache.renderType = submit.renderType();
    }

    @Redirect(method = "prepareModel", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/model/Model;renderToBuffer(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;III)V"))
    private void allotrope$render(Model<?> model, PoseStack poseStack, VertexConsumer buffer, int light, int overlay, int color) {
        ModelCache.render(model, poseStack, buffer, light, overlay, color);
    }
}
