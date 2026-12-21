package dev.allotrope.mixin.render_fast;

import com.mojang.blaze3d.pipeline.PipelineCache;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import java.util.Arrays;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Direct-mapped identity cache for {@link PipelineCache#get(RenderPipeline, RenderPassLayout.Subpass)}.
 * Eliminates per-draw {@code new PipelineCache$Key}, {@code Object2ReferenceOpenHashMap.get}, and deep
 * {@code RenderPassLayout$Subpass.equals} calls.
 */
@Mixin(PipelineCache.class)
public abstract class PipelineCacheFastMixin {
    @Unique private static final int ALLOTROPE_MASK = 127;

    @Unique private final RenderPipeline[] allotrope$keysP = new RenderPipeline[ALLOTROPE_MASK + 1];
    @Unique private final RenderPassLayout.Subpass[] allotrope$keysS = new RenderPassLayout.Subpass[ALLOTROPE_MASK + 1];
    @Unique private final CompiledRenderPipeline[] allotrope$vals = new CompiledRenderPipeline[ALLOTROPE_MASK + 1];

    @Inject(
            method = "get(Lcom/mojang/blaze3d/pipeline/RenderPipeline;Lcom/mojang/renderpearl/api/pipeline/RenderPassLayout$Subpass;)Lcom/mojang/renderpearl/api/pipeline/CompiledRenderPipeline;",
            at = @At("HEAD"),
            cancellable = true
    )
    private void allotrope$fastGet(
            RenderPipeline pipeline, RenderPassLayout.Subpass subpass,
            CallbackInfoReturnable<CompiledRenderPipeline> cir
    ) {
        int slot = allotrope$slot(pipeline, subpass);
        if (this.allotrope$keysP[slot] == pipeline && this.allotrope$keysS[slot] == subpass) {
            CompiledRenderPipeline v = this.allotrope$vals[slot];
            if (v != null) {
                cir.setReturnValue(v);
            }
        }
    }

    @Inject(
            method = "get(Lcom/mojang/blaze3d/pipeline/RenderPipeline;Lcom/mojang/renderpearl/api/pipeline/RenderPassLayout$Subpass;)Lcom/mojang/renderpearl/api/pipeline/CompiledRenderPipeline;",
            at = @At("RETURN")
    )
    private void allotrope$storeGet(
            RenderPipeline pipeline, RenderPassLayout.Subpass subpass,
            CallbackInfoReturnable<CompiledRenderPipeline> cir
    ) {
        CompiledRenderPipeline v = cir.getReturnValue();
        if (v != null && pipeline != null && subpass != null) {
            int slot = allotrope$slot(pipeline, subpass);
            this.allotrope$keysP[slot] = pipeline;
            this.allotrope$keysS[slot] = subpass;
            this.allotrope$vals[slot] = v;
        }
    }

    @Inject(method = "insert", at = @At("TAIL"))
    private void allotrope$onInsert(PipelineCache.Key key, CompiledRenderPipeline pipeline, CallbackInfo ci) {
        if (key != null && pipeline != null) {
            RenderPipeline p = key.pipeline();
            RenderPassLayout.Subpass s = key.subpass();
            if (p != null && s != null) {
                int slot = allotrope$slot(p, s);
                this.allotrope$keysP[slot] = p;
                this.allotrope$keysS[slot] = s;
                this.allotrope$vals[slot] = pipeline;
            }
        }
    }

    @Inject(method = "clear", at = @At("TAIL"))
    private void allotrope$onClear(CallbackInfo ci) {
        Arrays.fill(this.allotrope$keysP, null);
        Arrays.fill(this.allotrope$keysS, null);
        Arrays.fill(this.allotrope$vals, null);
    }

    @Unique
    private static int allotrope$slot(RenderPipeline p, RenderPassLayout.Subpass s) {
        int h = System.identityHashCode(p) * 31 + System.identityHashCode(s);
        h ^= (h >>> 16);
        return h & ALLOTROPE_MASK;
    }
}
