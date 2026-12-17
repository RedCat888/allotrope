package dev.allotrope.mixin.entity_extract;

import dev.allotrope.util.EntityLightHolder;
import dev.allotrope.util.LightEpoch;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Caches {@link EntityRenderer#getPackedLightCoords} per {@link LivingEntity} within the same client tick,
 * {@link LightEpoch}, block cell, and fire state. Eliminates redundant {@link BlockPos} allocations and
 * light-engine map lookups across frames between 20 Hz ticks while preserving exact renderer overrides.
 */
@Mixin(EntityRenderer.class)
public abstract class EntityRendererLightCacheMixin<T extends Entity> {
    @Inject(method = "getPackedLightCoords", at = @At("HEAD"), cancellable = true)
    private void allotrope$tryCachedLight(T entity, float partialTicks, CallbackInfoReturnable<Integer> cir) {
        if (!(entity instanceof LivingEntity)) {
            return;
        }
        Level level = entity.level();
        if (level == null) {
            return;
        }
        long tick = level.getGameTime();
        int epoch = LightEpoch.current();
        double px = Mth.lerp(partialTicks, entity.xo, entity.getX());
        double py = Mth.lerp(partialTicks, entity.yo, entity.getY()) + entity.getEyeHeight();
        double pz = Mth.lerp(partialTicks, entity.zo, entity.getZ());
        long pos = BlockPos.asLong(Mth.floor(px), Mth.floor(py), Mth.floor(pz));
        boolean fire = entity.isOnFire();
        EntityLightHolder holder = (EntityLightHolder) entity;
        if (holder.allotrope$lightTick() == tick
                && holder.allotrope$lightEpoch() == epoch
                && holder.allotrope$lightPos() == pos
                && holder.allotrope$lightFire() == fire) {
            cir.setReturnValue(holder.allotrope$lightValue());
        }
    }

    @Inject(method = "getPackedLightCoords", at = @At("RETURN"))
    private void allotrope$storeCachedLight(T entity, float partialTicks, CallbackInfoReturnable<Integer> cir) {
        if (!(entity instanceof LivingEntity)) {
            return;
        }
        Level level = entity.level();
        if (level == null) {
            return;
        }
        long tick = level.getGameTime();
        int epoch = LightEpoch.current();
        double px = Mth.lerp(partialTicks, entity.xo, entity.getX());
        double py = Mth.lerp(partialTicks, entity.yo, entity.getY()) + entity.getEyeHeight();
        double pz = Mth.lerp(partialTicks, entity.zo, entity.getZ());
        long pos = BlockPos.asLong(Mth.floor(px), Mth.floor(py), Mth.floor(pz));
        boolean fire = entity.isOnFire();
        ((EntityLightHolder) entity).allotrope$setLightCache(tick, epoch, pos, fire, cir.getReturnValueI());
    }
}
