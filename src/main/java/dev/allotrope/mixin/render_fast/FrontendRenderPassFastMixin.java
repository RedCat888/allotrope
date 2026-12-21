package dev.allotrope.mixin.render_fast;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.backend.api.RenderPassBackend;
import com.mojang.renderpearl.frontend.FrontendRenderPass;
import com.mojang.renderpearl.frontend.FrontendRenderPipeline;
import dev.allotrope.render.FastUniformLookup;
import dev.allotrope.render.PooledUniformMap;
import dev.allotrope.render.UniformSlots;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import java.util.HashMap;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Eliminates Stream pipeline allocations and {@link HashMap} uniform overhead inside {@link FrontendRenderPass}:
 * <ul>
 *   <li>Replaces {@code attachmentTextureViews.stream().map(GpuTextureView::texture).toList()} with direct {@code List.of(...)}.</li>
 *   <li>Replaces the per-pass {@code HashMap<String, Object>} with a pooled 32-slot bitmask {@link PooledUniformMap}.</li>
 *   <li>Dispatches {@code setUniform} and {@code setPipeline} uniform rebinding in O(1) via {@code passMask & pipelineMask}
 *       with zero hashing, zero {@code String.equals}, and zero lambda/iterator overhead.</li>
 * </ul>
 */
@Mixin(FrontendRenderPass.class)
public abstract class FrontendRenderPassFastMixin {
    @Unique
    private static @Nullable PooledUniformMap allotrope$cachedUniforms;

    @Shadow @Final private List<GpuTextureView> attachmentTextureViews;
    @Shadow @Final @Mutable private List<GpuTexture> attachmentTextures;
    @Shadow @Final protected HashMap<String, Object> uniforms;
    @Shadow @Final private RenderPassBackend backend;
    @Shadow private FrontendRenderPipeline boundPipeline;

    @Inject(method = "setUniform(Ljava/lang/String;Ljava/lang/Object;)V", at = @At("HEAD"), cancellable = true)
    private void allotrope$fastSetUniform(String name, Object value, CallbackInfo ci) {
        if (!(this.uniforms instanceof PooledUniformMap pm)) {
            return;
        }
        int slot = UniformSlots.slotOf(name);
        if (slot < 0) {
            return;
        }
        pm.putSlot(slot, value);
        FrontendRenderPipeline bp = this.boundPipeline;
        if (bp != null) {
            byte idx = ((FastUniformLookup) (Object) bp).allotrope$slotToIdx()[slot];
            if (idx >= 0) {
                this.backend.setUniform(idx, value);
            }
        }
        ci.cancel();
    }

    @Redirect(
            method = "setPipeline",
            at = @At(value = "INVOKE", target = "Ljava/util/HashMap;forEach(Ljava/util/function/BiConsumer;)V")
    )
    private void allotrope$fastRebindUniforms(HashMap<String, Object> map, BiConsumer<String, Object> action) {
        FrontendRenderPipeline bp = this.boundPipeline;
        if (bp != null && map instanceof PooledUniformMap pm) {
            FastUniformLookup fl = (FastUniformLookup) (Object) bp;
            long m = pm.slotMask & fl.allotrope$slotMask();
            if (m != 0L) {
                byte[] pSlots = fl.allotrope$slotToIdx();
                Object[] vals = pm.slotVals;
                RenderPassBackend be = this.backend;
                while (m != 0L) {
                    int s = Long.numberOfTrailingZeros(m);
                    m &= m - 1L;
                    be.setUniform(pSlots[s], vals[s]);
                }
            }
            if (pm.hasExtraEntries()) {
                pm.forEachExtra(action);
            }
            return;
        }
        map.forEach(action);
    }

    @Redirect(
            method = "setUniform(Ljava/lang/String;Ljava/lang/Object;)V",
            at = @At(value = "INVOKE", target = "Lit/unimi/dsi/fastutil/objects/Object2IntMap;getOrDefault(Ljava/lang/Object;I)I")
    )
    private int allotrope$fastUniformIndex(Object2IntMap<String> map, Object key, int defaultValue) {
        FrontendRenderPipeline bp = this.boundPipeline;
        if (bp != null && key instanceof String s) {
            return ((FastUniformLookup) (Object) bp).allotrope$uniformIndex(s);
        }
        return map.getOrDefault(key, defaultValue);
    }

    @Redirect(
            method = "<init>",
            at = @At(value = "NEW", target = "()Ljava/util/HashMap;")
    )
    private HashMap<String, Object> allotrope$borrowUniformMap() {
        if (RenderSystem.isOnRenderThread()) {
            PooledUniformMap cached = allotrope$cachedUniforms;
            if (cached != null) {
                allotrope$cachedUniforms = null;
                return cached;
            }
        }
        return new PooledUniformMap();
    }

    @Inject(method = "close", at = @At("TAIL"))
    private void allotrope$returnUniformMap(CallbackInfo ci) {
        if (this.uniforms instanceof PooledUniformMap pooled) {
            pooled.clear();
            if (RenderSystem.isOnRenderThread() && allotrope$cachedUniforms == null) {
                allotrope$cachedUniforms = pooled;
            }
        }
    }

    @Redirect(
            method = "<init>",
            at = @At(value = "INVOKE", target = "Ljava/util/List;stream()Ljava/util/stream/Stream;")
    )
    private Stream<GpuTextureView> allotrope$skipStream(List<GpuTextureView> views) {
        return null;
    }

    @Redirect(
            method = "<init>",
            at = @At(value = "INVOKE", target = "Ljava/util/stream/Stream;map(Ljava/util/function/Function;)Ljava/util/stream/Stream;")
    )
    private Stream<GpuTexture> allotrope$skipMap(Stream<GpuTextureView> stream, Function<GpuTextureView, GpuTexture> mapper) {
        return null;
    }

    @Redirect(
            method = "<init>",
            at = @At(value = "INVOKE", target = "Ljava/util/stream/Stream;toList()Ljava/util/List;")
    )
    private List<GpuTexture> allotrope$buildAttachmentTextures(Stream<GpuTexture> stream) {
        List<GpuTextureView> views = this.attachmentTextureViews;
        int n = views.size();
        return switch (n) {
            case 0 -> List.of();
            case 1 -> List.of(views.get(0).texture());
            case 2 -> List.of(views.get(0).texture(), views.get(1).texture());
            case 3 -> List.of(views.get(0).texture(), views.get(1).texture(), views.get(2).texture());
            default -> {
                GpuTexture[] arr = new GpuTexture[n];
                for (int i = 0; i < n; i++) {
                    arr[i] = views.get(i).texture();
                }
                yield List.of(arr);
            }
        };
    }
}
