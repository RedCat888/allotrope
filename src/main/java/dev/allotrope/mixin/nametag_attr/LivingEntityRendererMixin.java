package dev.allotrope.mixin.nametag_attr;

import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * {@code extractNameTags} reads NAME_TAG_DISTANCE / BELOW_NAME_DISTANCE through {@code getAttribute(..).getValue()},
 * i.e. {@code AttributeMap.getInstance -> computeIfAbsent -> AttributeSupplier.createInstance}; profiled at ~6% of
 * render-thread time with ~950 mobs. {@code getAttributeValue} returns the identical value (live instance if present,
 * else the supplier default) without materializing an instance. Client entities never sync attributes, so not
 * caching an instance has no observable effect.
 */
@Mixin(LivingEntityRenderer.class)
public abstract class LivingEntityRendererMixin<T extends LivingEntity, S extends LivingEntityRenderState> extends EntityRenderer<T, S> {
    protected LivingEntityRendererMixin(EntityRendererProvider.Context context) {
        super(context);
    }

    @Inject(method = "extractNameTags(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;F)V",
            at = @At("HEAD"), cancellable = true)
    @SuppressWarnings("unchecked")
    private void allotrope$extractNameTags(LivingEntity entity, LivingEntityRenderState state, float partialTicks, CallbackInfo ci) {
        ci.cancel();
        this.extractNameTags((T) entity, (S) state, partialTicks,
                entity.getAttributeValue(Attributes.NAME_TAG_DISTANCE), entity.getAttributeValue(Attributes.BELOW_NAME_DISTANCE));
    }
}
