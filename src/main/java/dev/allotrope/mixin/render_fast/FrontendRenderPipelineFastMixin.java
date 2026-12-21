package dev.allotrope.mixin.render_fast;

import com.mojang.renderpearl.frontend.FrontendRenderPipeline;
import dev.allotrope.render.FastUniformLookup;
import dev.allotrope.render.UniformSlots;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import java.util.Arrays;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Precomputes an O(1) 32-slot bitmask and {@code byte[32]} index table for {@link FrontendRenderPipeline#uniformIndices()},
 * plus interned fallback keys, replacing {@code Object2IntOpenHashMap.getOrDefault} and {@code String.equals} on every
 * {@code setUniform} and {@code setPipeline} call.
 */
@Mixin(FrontendRenderPipeline.class)
public abstract class FrontendRenderPipelineFastMixin implements FastUniformLookup {
    @Shadow @Final private Object2IntMap<String> uniformIndices;

    @Unique private byte[] allotrope$slotToIdx;
    @Unique private long allotrope$slotMask;
    @Unique private String[] allotrope$uKeys;
    @Unique private int[] allotrope$uVals;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void allotrope$initUniformLookup(CallbackInfo ci) {
        byte[] s2i = new byte[UniformSlots.MAX_SLOTS];
        Arrays.fill(s2i, (byte) -1);
        long mask = 0L;

        Object2IntMap<String> map = this.uniformIndices;
        if (map == null || map.isEmpty()) {
            this.allotrope$slotToIdx = s2i;
            this.allotrope$slotMask = 0L;
            this.allotrope$uKeys = new String[0];
            this.allotrope$uVals = new int[0];
            return;
        }
        int n = map.size();
        String[] ks = new String[n];
        int[] vs = new int[n];
        int i = 0;
        for (Object2IntMap.Entry<String> e : map.object2IntEntrySet()) {
            String k = e.getKey().intern();
            int v = e.getIntValue();
            ks[i] = k;
            vs[i] = v;
            i++;
            if (v >= 0 && v < 127) {
                int slot = UniformSlots.register(k);
                if (slot >= 0) {
                    s2i[slot] = (byte) v;
                    mask |= (1L << slot);
                }
            }
        }
        this.allotrope$slotToIdx = s2i;
        this.allotrope$slotMask = mask;
        this.allotrope$uKeys = ks;
        this.allotrope$uVals = vs;
    }

    @Override
    public byte[] allotrope$slotToIdx() {
        return this.allotrope$slotToIdx;
    }

    @Override
    public long allotrope$slotMask() {
        return this.allotrope$slotMask;
    }

    @Override
    public int allotrope$uniformIndex(String name) {
        int slot = UniformSlots.slotOf(name);
        if (slot >= 0) {
            byte idx = this.allotrope$slotToIdx[slot];
            if (idx >= 0) return idx;
            // Could still be absent or >= 127; check fallback only if not in standard range
            if ((this.allotrope$slotMask & (1L << slot)) == 0L && this.allotrope$uKeys.length <= UniformSlots.MAX_SLOTS) {
                return -1;
            }
        }
        String[] ks = this.allotrope$uKeys;
        int n = ks.length;
        for (int i = 0; i < n; i++) {
            if (ks[i] == name) {
                return this.allotrope$uVals[i];
            }
        }
        for (int i = 0; i < n; i++) {
            if (name.equals(ks[i])) {
                return this.allotrope$uVals[i];
            }
        }
        return -1;
    }
}
