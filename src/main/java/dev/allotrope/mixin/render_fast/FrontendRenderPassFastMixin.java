package dev.allotrope.mixin.render_fast;

import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.frontend.FrontendRenderPass;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Stream;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Replaces {@code attachmentTextureViews.stream().map(GpuTextureView::texture).toList()} inside
 * {@link FrontendRenderPass}'s constructor with direct {@code List.of(...)} construction (eliminating Java Stream
 * pipeline allocations that accounted for ~78% of render-thread allocations in terrain-heavy scenes).
 */
@Mixin(FrontendRenderPass.class)
public abstract class FrontendRenderPassFastMixin {
    @Shadow @Final private List<GpuTextureView> attachmentTextureViews;
    @Shadow @Final @Mutable private List<GpuTexture> attachmentTextures;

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
