package dev.allotrope.mixin.entity_extract;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Pose;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Mirrors {@link Entity#DATA_SHARED_FLAGS_ID} and {@link Entity#DATA_POSE} into direct fields on {@link Entity}
 * so hot render-thread queries ({@code isCurrentlyGlowing}, {@code isInvisible}, {@code isShiftKeyDown},
 * {@code isOnFire}, {@code getPose}, {@code hasPose}) avoid {@link SynchedEntityData#get} indirection and unboxing.
 */
@Mixin(Entity.class)
public abstract class EntitySharedFlagsMixin {
    @Shadow @Final protected static EntityDataAccessor<Byte> DATA_SHARED_FLAGS_ID;
    @Shadow @Final protected static EntityDataAccessor<Pose> DATA_POSE;
    @Shadow @Final protected SynchedEntityData entityData;

    @Unique private byte allotrope$sharedFlags;
    @Unique private Pose allotrope$pose = Pose.STANDING;

    /**
     * @author allotrope
     * @reason read primitive cached shared-flags byte instead of SynchedEntityData.get + Byte unboxing
     */
    @Overwrite
    protected boolean getSharedFlag(int flag) {
        return (this.allotrope$sharedFlags & (1 << flag)) != 0;
    }

    /**
     * @author allotrope
     * @reason read cached Pose field instead of SynchedEntityData.get
     */
    @Overwrite
    public Pose getPose() {
        return this.allotrope$pose;
    }

    @Inject(method = "setSharedFlag", at = @At("TAIL"))
    private void allotrope$syncSetSharedFlag(int flag, boolean value, CallbackInfo ci) {
        if (value) {
            this.allotrope$sharedFlags = (byte) (this.allotrope$sharedFlags | (1 << flag));
        } else {
            this.allotrope$sharedFlags = (byte) (this.allotrope$sharedFlags & ~(1 << flag));
        }
    }

    @Inject(method = "setPose", at = @At("TAIL"))
    private void allotrope$syncSetPose(Pose pose, CallbackInfo ci) {
        this.allotrope$pose = pose;
    }

    @Inject(method = "onSyncedDataUpdated(Lnet/minecraft/network/syncher/EntityDataAccessor;)V", at = @At("HEAD"))
    private void allotrope$syncFromNetwork(EntityDataAccessor<?> accessor, CallbackInfo ci) {
        if (DATA_SHARED_FLAGS_ID.equals(accessor)) {
            this.allotrope$sharedFlags = this.entityData.get(DATA_SHARED_FLAGS_ID);
        } else if (DATA_POSE.equals(accessor)) {
            this.allotrope$pose = this.entityData.get(DATA_POSE);
        }
    }
}
