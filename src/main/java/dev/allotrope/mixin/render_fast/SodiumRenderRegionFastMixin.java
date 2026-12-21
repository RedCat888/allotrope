package dev.allotrope.mixin.render_fast;

import java.util.Arrays;
import net.caffeinemc.mods.sodium.client.gpu.device.batch.MultiDrawBatch;
import net.caffeinemc.mods.sodium.client.render.chunk.data.SectionRenderDataStorage;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.DefaultTerrainRenderPasses;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.TerrainRenderPass;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Mirrors Sodium's per-pass {@link SectionRenderDataStorage} and {@link MultiDrawBatch} maps on {@link RenderRegion}
 * in flat 4-element arrays indexed by {@link DefaultTerrainRenderPasses#getPassIndex(TerrainRenderPass)}, eliminating
 * {@code Reference2ReferenceOpenHashMap.get} lookups for every visible region on every terrain pass. Loaded only when
 * Sodium is present.
 */
@Mixin(value = RenderRegion.class, remap = false)
public abstract class SodiumRenderRegionFastMixin {
    @Unique private static final int ALLOTROPE_PASS_SLOTS = 4;

    @Unique private final SectionRenderDataStorage[] allotrope$storages = new SectionRenderDataStorage[ALLOTROPE_PASS_SLOTS];
    @Unique private final MultiDrawBatch[] allotrope$batches = new MultiDrawBatch[ALLOTROPE_PASS_SLOTS];
    @Unique private int allotrope$storagePopulatedMask;

    @Inject(method = "getStorage", at = @At("HEAD"), cancellable = true)
    private void allotrope$fastGetStorage(TerrainRenderPass pass, CallbackInfoReturnable<SectionRenderDataStorage> cir) {
        int idx = DefaultTerrainRenderPasses.getPassIndex(pass);
        if (idx >= 0 && idx < ALLOTROPE_PASS_SLOTS && (this.allotrope$storagePopulatedMask & (1 << idx)) != 0) {
            cir.setReturnValue(this.allotrope$storages[idx]);
        }
    }

    @Inject(method = "getStorage", at = @At("RETURN"))
    private void allotrope$cacheGetStorage(TerrainRenderPass pass, CallbackInfoReturnable<SectionRenderDataStorage> cir) {
        int idx = DefaultTerrainRenderPasses.getPassIndex(pass);
        if (idx >= 0 && idx < ALLOTROPE_PASS_SLOTS) {
            this.allotrope$storages[idx] = cir.getReturnValue();
            this.allotrope$storagePopulatedMask |= (1 << idx);
        }
    }

    @Inject(method = "createStorage", at = @At("RETURN"))
    private void allotrope$cacheCreateStorage(TerrainRenderPass pass, CallbackInfoReturnable<SectionRenderDataStorage> cir) {
        int idx = DefaultTerrainRenderPasses.getPassIndex(pass);
        if (idx >= 0 && idx < ALLOTROPE_PASS_SLOTS) {
            this.allotrope$storages[idx] = cir.getReturnValue();
            this.allotrope$storagePopulatedMask |= (1 << idx);
        }
    }

    @Inject(method = "getCachedBatch", at = @At("HEAD"), cancellable = true)
    private void allotrope$fastGetBatch(TerrainRenderPass pass, CallbackInfoReturnable<MultiDrawBatch> cir) {
        int idx = DefaultTerrainRenderPasses.getPassIndex(pass);
        if (idx >= 0 && idx < ALLOTROPE_PASS_SLOTS) {
            MultiDrawBatch cached = this.allotrope$batches[idx];
            if (cached != null) {
                cir.setReturnValue(cached);
            }
        }
    }

    @Inject(method = "getCachedBatch", at = @At("RETURN"))
    private void allotrope$cacheGetBatch(TerrainRenderPass pass, CallbackInfoReturnable<MultiDrawBatch> cir) {
        int idx = DefaultTerrainRenderPasses.getPassIndex(pass);
        if (idx >= 0 && idx < ALLOTROPE_PASS_SLOTS) {
            this.allotrope$batches[idx] = cir.getReturnValue();
        }
    }

    @Inject(method = "clearCachedBatchFor", at = @At("HEAD"), cancellable = true)
    private void allotrope$fastClearBatch(TerrainRenderPass pass, CallbackInfo ci) {
        int idx = DefaultTerrainRenderPasses.getPassIndex(pass);
        if (idx >= 0 && idx < ALLOTROPE_PASS_SLOTS) {
            MultiDrawBatch cached = this.allotrope$batches[idx];
            if (cached != null) {
                cached.clear();
                ci.cancel();
            }
        }
    }

    @Inject(method = "delete", at = @At("TAIL"))
    private void allotrope$clearArraysOnDelete(CallbackInfo ci) {
        Arrays.fill(this.allotrope$storages, null);
        Arrays.fill(this.allotrope$batches, null);
        this.allotrope$storagePopulatedMask = 0;
    }
}
