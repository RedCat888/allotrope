package dev.allotrope.mixin.render_fast;

import net.caffeinemc.mods.sodium.client.render.chunk.lists.VisibleChunkCollector;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegionManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Caches the last-seen {@link RenderRegion} on {@link VisibleChunkCollector} during spatial tree traversal.
 * Because Sodium's {@code TraversableTree} visits adjacent sections in Morton/octree order, ~95%+ of consecutive
 * {@code visit(x, y, z)} calls fall in the same 8×4×8 region, eliminating nearly all {@code Long2ReferenceOpenHashMap}
 * lookups in {@link RenderRegionManager#getForChunk}. Loaded only when Sodium is present.
 */
@Mixin(value = VisibleChunkCollector.class, remap = false)
public abstract class SodiumVisibleChunkCollectorMixin {
    @Unique private long allotrope$lastKey = Long.MIN_VALUE;
    @Unique private RenderRegion allotrope$lastRegion;

    @Redirect(
            method = "visit",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/caffeinemc/mods/sodium/client/render/chunk/region/RenderRegionManager;getForChunk(III)Lnet/caffeinemc/mods/sodium/client/render/chunk/region/RenderRegion;"
            )
    )
    private RenderRegion allotrope$cachedGetForChunk(RenderRegionManager manager, int x, int y, int z) {
        long key = RenderRegion.key(
                x >> RenderRegion.REGION_WIDTH_SH,
                y >> RenderRegion.REGION_HEIGHT_SH,
                z >> RenderRegion.REGION_LENGTH_SH
        );
        if (key == this.allotrope$lastKey) {
            return this.allotrope$lastRegion;
        }
        RenderRegion region = manager.getForChunk(x, y, z);
        this.allotrope$lastKey = key;
        this.allotrope$lastRegion = region;
        return region;
    }
}
