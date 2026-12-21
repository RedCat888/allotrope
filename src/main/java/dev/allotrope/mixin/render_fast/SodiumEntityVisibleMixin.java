package dev.allotrope.mixin.render_fast;

import dev.allotrope.util.DefaultCullBoxAccess;
import net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Eliminates the per-entity {@link Entity#getInterpolatedBoundingBox(float)} {@link AABB} allocation inside
 * {@link SodiumWorldRenderer#isEntityVisible} when the renderer uses the default culling box. Loaded only when
 * Sodium is present.
 */
@Mixin(value = SodiumWorldRenderer.class, remap = false)
public abstract class SodiumEntityVisibleMixin {
    @Unique private static final double ALLOTROPE_MAX_ENTITY_CHECK_VOLUME = 204800.0;

    @Shadow @Final private Minecraft client;
    @Shadow private boolean useEntityCulling;
    @Shadow public abstract boolean isBoxVisible(double minX, double minY, double minZ, double maxX, double maxY, double maxZ);

    @Inject(method = "isEntityVisible", at = @At("HEAD"), cancellable = true)
    private <T extends Entity, S extends EntityRenderState> void allotrope$isEntityVisibleNoAlloc(
            EntityRenderer<T, S> renderer, T entity, float tickDelta, CallbackInfoReturnable<Boolean> cir
    ) {
        if (!this.useEntityCulling) {
            cir.setReturnValue(true);
            return;
        }
        if (this.client.shouldEntityAppearGlowing(entity) || entity.shouldShowName()) {
            cir.setReturnValue(true);
            return;
        }
        if (!(renderer instanceof DefaultCullBoxAccess acc) || !acc.allotrope$usesDefaultCullBox()) {
            return;
        }
        AABB raw = entity.getBoundingBox();
        double ex = entity.getX();
        double ey = entity.getY();
        double ez = entity.getZ();
        double dx = entity.xOld == ex ? 0.0 : Mth.lerp((double) tickDelta, entity.xOld, ex) - ex;
        double dy = entity.yOld == ey ? 0.0 : Mth.lerp((double) tickDelta, entity.yOld, ey) - ey;
        double dz = entity.zOld == ez ? 0.0 : Mth.lerp((double) tickDelta, entity.zOld, ez) - ez;
        double minX = raw.minX + dx;
        double minY = raw.minY + dy;
        double minZ = raw.minZ + dz;
        double maxX = raw.maxX + dx;
        double maxY = raw.maxY + dy;
        double maxZ = raw.maxZ + dz;
        double vol = (maxX - minX) * (maxY - minY) * (maxZ - minZ);
        if (vol > ALLOTROPE_MAX_ENTITY_CHECK_VOLUME) {
            cir.setReturnValue(true);
            return;
        }
        cir.setReturnValue(this.isBoxVisible(minX, minY, minZ, maxX, maxY, maxZ));
    }
}
