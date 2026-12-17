package dev.allotrope.mixin.entity_extract;

import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Leashable;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Eliminates the per-entity per-frame {@code AABB.inflate(0.5)} allocation inside {@link EntityRenderer#shouldRender}
 * by passing the inflated 6 doubles directly to {@link Frustum#cubeInFrustum}. Compatible with Sodium's
 * {@code @WrapMethod} on {@code shouldRender}.
 */
@Mixin(EntityRenderer.class)
public abstract class EntityRendererCullingMixin<T extends Entity> {
    @Shadow @Final protected EntityRenderDispatcher entityRenderDispatcher;
    @Shadow protected abstract boolean affectedByCulling(T entity);
    @Shadow protected abstract AABB getBoundingBoxForCulling(T entity, float partialTicks);

    @Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true)
    private void allotrope$shouldRenderNoAlloc(
            T entity, Frustum culler, double camX, double camY, double camZ, float partialTicks,
            CallbackInfoReturnable<Boolean> cir
    ) {
        if (!entity.shouldRender(camX, camY, camZ)) {
            cir.setReturnValue(false);
            return;
        }
        if (!this.affectedByCulling(entity)) {
            cir.setReturnValue(true);
            return;
        }
        AABB raw = this.getBoundingBoxForCulling(entity, partialTicks);
        double minX = raw.minX - 0.5;
        double minY = raw.minY - 0.5;
        double minZ = raw.minZ - 0.5;
        double maxX = raw.maxX + 0.5;
        double maxY = raw.maxY + 0.5;
        double maxZ = raw.maxZ + 0.5;
        double size = ((maxX - minX) + (maxY - minY) + (maxZ - minZ)) / 3.0;
        if (Double.isNaN(minX) || Double.isNaN(minY) || Double.isNaN(minZ)
                || Double.isNaN(maxX) || Double.isNaN(maxY) || Double.isNaN(maxZ)
                || size == 0.0) {
            minX = entity.getX() - 2.0;
            minY = entity.getY() - 2.0;
            minZ = entity.getZ() - 2.0;
            maxX = entity.getX() + 2.0;
            maxY = entity.getY() + 2.0;
            maxZ = entity.getZ() + 2.0;
        }
        int res = ((FrustumAccessor) culler).allotrope$cubeInFrustum(minX, minY, minZ, maxX, maxY, maxZ);
        if (res == -2 || res == -1) {
            cir.setReturnValue(true);
            return;
        }
        if (entity instanceof Leashable leashable && leashable.getLeashHolder() != null) {
            return; // Let vanilla handle the rare leashed-entity box union
        }
        cir.setReturnValue(false);
    }
}
