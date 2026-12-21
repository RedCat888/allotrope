package dev.allotrope.mixin.parallel_entities;

import dev.allotrope.util.EntityTypeDeferredAccess;
import net.minecraft.world.entity.EntityType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(EntityType.class)
public abstract class EntityTypeDeferredMixin implements EntityTypeDeferredAccess {
    @Unique private volatile byte allotrope$deferredMaxOrder = -1;
    @Unique private int allotrope$rendererSlot = -1;

    @Override
    public byte allotrope$deferredMaxOrder() {
        return this.allotrope$deferredMaxOrder;
    }

    @Override
    public void allotrope$setDeferredMaxOrder(byte maxOrder) {
        this.allotrope$deferredMaxOrder = maxOrder;
    }

    @Override
    public int allotrope$rendererSlot() {
        return this.allotrope$rendererSlot;
    }

    @Override
    public void allotrope$setRendererSlot(int slot) {
        this.allotrope$rendererSlot = slot;
    }
}
