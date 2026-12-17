package dev.allotrope.mixin.entity_extract;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.world.entity.AgeableMob;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Mirrors {@link AgeableMob#DATA_BABY_ID} into a primitive boolean field so {@code AgeableMobRenderer}
 * and model extraction avoid {@code SynchedEntityData.get} + {@code Boolean} unboxing on every farm mob.
 */
@Mixin(AgeableMob.class)
public abstract class AgeableMobBabyCacheMixin extends PathfinderMob {
    @Shadow @Final private static EntityDataAccessor<Boolean> DATA_BABY_ID;

    @Unique private boolean allotrope$baby;

    protected AgeableMobBabyCacheMixin(EntityType<? extends PathfinderMob> type, Level level) {
        super(type, level);
    }

    /**
     * @author allotrope
     * @reason read cached primitive baby flag instead of SynchedEntityData.get
     */
    @Overwrite
    public final boolean isBaby() {
        return this.allotrope$baby;
    }

    @Inject(method = "setBaby", at = @At("TAIL"))
    private void allotrope$syncSetBaby(boolean baby, CallbackInfo ci) {
        this.allotrope$baby = baby;
    }

    @Inject(method = "onSyncedDataUpdated", at = @At("HEAD"))
    private void allotrope$syncBabyFromNetwork(EntityDataAccessor<?> accessor, CallbackInfo ci) {
        if (DATA_BABY_ID.equals(accessor)) {
            this.allotrope$baby = this.entityData.get(DATA_BABY_ID);
        }
    }
}
