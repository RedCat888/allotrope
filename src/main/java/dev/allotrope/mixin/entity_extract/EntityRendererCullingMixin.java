package dev.allotrope.mixin.entity_extract;

import dev.allotrope.util.DefaultCullBoxAccess;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Leashable;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Eliminates both the {@code AABB.inflate(0.5)} and {@code Entity.getInterpolatedBoundingBox(partialTicks)}
 * {@link AABB} allocations inside {@link EntityRenderer#shouldRender} by passing the interpolated, inflated
 * 6 doubles directly to {@link Frustum#cubeInFrustum}. Compatible with Sodium's {@code @WrapMethod}.
 */
@Mixin(EntityRenderer.class)
public abstract class EntityRendererCullingMixin<T extends Entity> implements DefaultCullBoxAccess {
    @Unique
    private static final ClassValue<Boolean> ALLOTROPE_DEFAULT_CULL_BOX = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            Class<?> c = type;
            while (c != null && c != EntityRenderer.class) {
                try {
                    c.getDeclaredMethod("getBoundingBoxForCulling", Entity.class, float.class);
                    return Boolean.FALSE;
                } catch (NoSuchMethodException ignored) {
                    // Also check bridge/specialized overloads matching (Entity-subtype, float)
                    for (var m : c.getDeclaredMethods()) {
                        if (m.getName().equals("getBoundingBoxForCulling")
                                && m.getParameterCount() == 2
                                && m.getParameterTypes()[1] == float.class) {
                            return Boolean.FALSE;
                        }
                    }
                }
                c = c.getSuperclass();
            }
            return Boolean.TRUE;
        }
    };

    @Shadow @Final protected EntityRenderDispatcher entityRenderDispatcher;
    @Shadow protected abstract boolean affectedByCulling(T entity);
    @Shadow protected abstract AABB getBoundingBoxForCulling(T entity, float partialTicks);

    @Unique private boolean allotrope$defaultCullBox;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void allotrope$initDefaultCullBox(EntityRendererProvider.Context ctx, CallbackInfo ci) {
        this.allotrope$defaultCullBox = ALLOTROPE_DEFAULT_CULL_BOX.get(this.getClass());
    }

    @Override
    public boolean allotrope$usesDefaultCullBox() {
        return this.allotrope$defaultCullBox;
    }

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
        double minX, minY, minZ, maxX, maxY, maxZ;
        if (this.allotrope$defaultCullBox) {
            AABB raw = entity.getBoundingBox();
            double ex = entity.getX();
            double ey = entity.getY();
            double ez = entity.getZ();
            double dx = entity.xOld == ex ? 0.0 : Mth.lerp((double) partialTicks, entity.xOld, ex) - ex;
            double dy = entity.yOld == ey ? 0.0 : Mth.lerp((double) partialTicks, entity.yOld, ey) - ey;
            double dz = entity.zOld == ez ? 0.0 : Mth.lerp((double) partialTicks, entity.zOld, ez) - ez;
            minX = raw.minX + dx - 0.5;
            minY = raw.minY + dy - 0.5;
            minZ = raw.minZ + dz - 0.5;
            maxX = raw.maxX + dx + 0.5;
            maxY = raw.maxY + dy + 0.5;
            maxZ = raw.maxZ + dz + 0.5;
        } else {
            AABB raw = this.getBoundingBoxForCulling(entity, partialTicks);
            minX = raw.minX - 0.5;
            minY = raw.minY - 0.5;
            minZ = raw.minZ - 0.5;
            maxX = raw.maxX + 0.5;
            maxY = raw.maxY + 0.5;
            maxZ = raw.maxZ + 0.5;
        }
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
