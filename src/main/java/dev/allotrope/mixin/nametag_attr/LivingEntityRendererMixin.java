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
 * Skips reading {@code NAME_TAG_DISTANCE} / {@code BELOW_NAME_DISTANCE} attributes entirely when
 * {@link #shouldShowName} is false (the vast majority of mobs), and uses {@code getAttributeValue} instead of
 * {@code getAttribute().getValue()} when true to avoid materializing {@code AttributeInstance} objects.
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
        if (this.entityRenderDispatcher.camera == null) {
            return;
        }
        double distSq = this.entityRenderDispatcher.distanceToSqr(entity);
        state.distanceToCameraSq = distSq;
        if (!this.shouldShowName((T) entity, distSq)) {
            return;
        }
        this.extractNameTags((T) entity, (S) state, partialTicks,
                entity.getAttributeValue(Attributes.NAME_TAG_DISTANCE),
                entity.getAttributeValue(Attributes.BELOW_NAME_DISTANCE));
    }
}
