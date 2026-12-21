package dev.allotrope.mixin.parallel_entities;

import dev.allotrope.util.EntityLookupSnapshotAccess;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.EntityLookup;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Maintains a lazily-rebuilt flat array snapshot of {@link EntityLookup#byId} values, invalidated only on
 * {@link #add} and {@link #remove}. Eliminates per-frame Guava/fastutil iterator churn when snapshotting entities
 * for parallel extraction.
 */
@Mixin(EntityLookup.class)
public abstract class EntityLookupSnapshotMixin<T extends EntityAccess> implements EntityLookupSnapshotAccess {
    @Unique private static final Object[] ALLOTROPE_EMPTY = new Object[0];

    @Shadow @Final private Int2ObjectMap<T> byId;

    @Unique private Object[] allotrope$snapshot = ALLOTROPE_EMPTY;
    @Unique private int allotrope$snapshotSize;
    @Unique private boolean allotrope$dirty = true;

    @Inject(method = "add", at = @At("TAIL"))
    private void allotrope$onAdd(T entity, CallbackInfo ci) {
        this.allotrope$dirty = true;
    }

    @Inject(method = "remove", at = @At("TAIL"))
    private void allotrope$onRemove(T entity, CallbackInfo ci) {
        this.allotrope$dirty = true;
        this.allotrope$snapshot = ALLOTROPE_EMPTY;
        this.allotrope$snapshotSize = 0;
    }

    @Override
    public Object[] allotrope$snapshot() {
        if (this.allotrope$dirty) {
            this.allotrope$rebuild();
        }
        return this.allotrope$snapshot;
    }

    @Override
    public int allotrope$snapshotSize() {
        if (this.allotrope$dirty) {
            this.allotrope$rebuild();
        }
        return this.allotrope$snapshotSize;
    }

    @Unique
    private void allotrope$rebuild() {
        int n = this.byId.size();
        if (n == 0) {
            this.allotrope$snapshot = ALLOTROPE_EMPTY;
            this.allotrope$snapshotSize = 0;
        } else {
            Object[] arr = new Object[n];
            int i = 0;
            for (T e : this.byId.values()) {
                if (i == arr.length) {
                    arr = java.util.Arrays.copyOf(arr, arr.length << 1);
                }
                arr[i++] = e;
            }
            this.allotrope$snapshot = arr;
            this.allotrope$snapshotSize = i;
        }
        this.allotrope$dirty = false;
    }
}
