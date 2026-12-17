package dev.allotrope.mixin.alloc_tick;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Avoids allocating a fresh {@link Vec3} in {@link Entity#setDeltaMovement(double, double, double)} when the velocity
 * is unchanged or equals {@link Vec3#ZERO}.
 */
@Mixin(Entity.class)
public abstract class EntityMovementAllocMixin {
    @Shadow
    private Vec3 deltaMovement;

    @Shadow
    public abstract void setDeltaMovement(Vec3 deltaMovement);

    @Inject(method = "setDeltaMovement(DDD)V", at = @At("HEAD"), cancellable = true)
    private void allotrope$setDeltaMovementNoAlloc(double xd, double yd, double zd, CallbackInfo ci) {
        Vec3 cur = this.deltaMovement;
        if (Double.doubleToRawLongBits(cur.x) == Double.doubleToRawLongBits(xd)
                && Double.doubleToRawLongBits(cur.y) == Double.doubleToRawLongBits(yd)
                && Double.doubleToRawLongBits(cur.z) == Double.doubleToRawLongBits(zd)) {
            ci.cancel();
            return;
        }
        if (Double.doubleToRawLongBits(xd) == 0L
                && Double.doubleToRawLongBits(yd) == 0L
                && Double.doubleToRawLongBits(zd) == 0L) {
            this.setDeltaMovement(Vec3.ZERO);
            ci.cancel();
        }
    }
}
