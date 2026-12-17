package dev.allotrope.mixin.render_fast;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.frontend.FrontendRenderPass;
import com.mojang.renderpearl.frontend.FrontendRenderPipeline;
import dev.allotrope.render.FastUniformLookup;
import dev.allotrope.render.PooledUniformMap;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import java.util.HashMap;
import java.util.List;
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
 *   <li>Replaces the per-pass {@code HashMap<String, Object>} with a pooled identity-first {@link PooledUniformMap}.</li>
 * </ul>
 */
@Mixin(FrontendRenderPass.class)
public abstract class FrontendRenderPassFastMixin {
    @Unique
    private static @Nullable PooledUniformMap allotrope$cachedUniforms;

    @Shadow @Final private List<GpuTextureView> attachmentTextureViews;
    @Shadow @Final @Mutable private List<GpuTexture> attachmentTextures;
    @Shadow @Final protected HashMap<String, Object> uniforms;
    @Shadow private FrontendRenderPipeline boundPipeline;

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
