package dev.allotrope.mixin.entity_extract;

import dev.allotrope.util.EntityLightHolder;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** Stores intra-tick packed light cache fields directly on {@link Entity} to avoid map lookups. */
@Mixin(Entity.class)
public abstract class EntityLightCacheMixin implements EntityLightHolder {
    @Unique private long allotrope$lightTick = Long.MIN_VALUE;
    @Unique private int allotrope$lightEpoch;
    @Unique private long allotrope$lightPos;
    @Unique private boolean allotrope$lightFire;
    @Unique private int allotrope$lightValue;

    @Override
    public long allotrope$lightTick() {
        return this.allotrope$lightTick;
    }

    @Override
    public int allotrope$lightEpoch() {
        return this.allotrope$lightEpoch;
    }

    @Override
    public long allotrope$lightPos() {
        return this.allotrope$lightPos;
    }

    @Override
    public boolean allotrope$lightFire() {
        return this.allotrope$lightFire;
    }

    @Override
    public int allotrope$lightValue() {
        return this.allotrope$lightValue;
    }

    @Override
    public void allotrope$setLightCache(long tick, int epoch, long pos, boolean fire, int value) {
        this.allotrope$lightTick = tick;
        this.allotrope$lightEpoch = epoch;
        this.allotrope$lightPos = pos;
        this.allotrope$lightFire = fire;
        this.allotrope$lightValue = value;
    }
}
