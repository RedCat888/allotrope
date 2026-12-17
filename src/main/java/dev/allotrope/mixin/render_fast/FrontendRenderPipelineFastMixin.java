package dev.allotrope.mixin.render_fast;

import com.mojang.renderpearl.frontend.FrontendRenderPipeline;
import dev.allotrope.render.FastUniformLookup;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Builds an identity-first flat lookup array for {@link FrontendRenderPipeline#uniformIndices()}, replacing
 * {@code Object2IntOpenHashMap.getOrDefault} + {@code String.equals} on every {@code setUniform} call.
 */
@Mixin(FrontendRenderPipeline.class)
public abstract class FrontendRenderPipelineFastMixin implements FastUniformLookup {
    @Shadow @Final private Object2IntMap<String> uniformIndices;

    @Unique private String[] allotrope$uKeys;
    @Unique private int[] allotrope$uVals;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void allotrope$initUniformLookup(CallbackInfo ci) {
        Object2IntMap<String> map = this.uniformIndices;
        if (map == null || map.isEmpty()) {
            this.allotrope$uKeys = new String[0];
            this.allotrope$uVals = new int[0];
            return;
        }
        int n = map.size();
        String[] ks = new String[n];
        int[] vs = new int[n];
        int i = 0;
        for (Object2IntMap.Entry<String> e : map.object2IntEntrySet()) {
            ks[i] = e.getKey();
            vs[i] = e.getIntValue();
            i++;
        }
        this.allotrope$uKeys = ks;
        this.allotrope$uVals = vs;
    }

    @Override
    public int allotrope$uniformIndex(String name) {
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
