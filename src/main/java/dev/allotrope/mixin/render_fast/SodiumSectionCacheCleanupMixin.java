package dev.allotrope.mixin.render_fast;

import it.unimi.dsi.fastutil.longs.Long2ReferenceLinkedOpenHashMap;
import net.caffeinemc.mods.sodium.client.world.cloned.ClonedChunkSection;
import net.caffeinemc.mods.sodium.client.world.cloned.ClonedChunkSectionCache;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Throttles Sodium's {@link ClonedChunkSectionCache#cleanup()} (which otherwise scans all ~512 entries via
 * {@code removeIf} on every single frame to evict 5-second-old entries) to run at most once every 50 ms (~20 Hz).
 * Loaded only when Sodium is present.
 */
@Mixin(value = ClonedChunkSectionCache.class, remap = false)
public abstract class SodiumSectionCacheCleanupMixin {
    @Unique private static final long ALLOTROPE_CLEANUP_INTERVAL_NS = 50_000_000L;

    @Shadow @Final private Long2ReferenceLinkedOpenHashMap<ClonedChunkSection> positionToEntry;
    @Shadow private long time;

    @Unique private long allotrope$lastCleanupNs;

    @Inject(method = "cleanup", at = @At("HEAD"), cancellable = true)
    private void allotrope$throttleCleanup(CallbackInfo ci) {
        if (this.positionToEntry.isEmpty()) {
            this.time = System.nanoTime();
            ci.cancel();
            return;
        }
        long now = System.nanoTime();
        if (now - this.allotrope$lastCleanupNs < ALLOTROPE_CLEANUP_INTERVAL_NS) {
            this.time = now;
            ci.cancel();
            return;
        }
        this.allotrope$lastCleanupNs = now;
    }
}
