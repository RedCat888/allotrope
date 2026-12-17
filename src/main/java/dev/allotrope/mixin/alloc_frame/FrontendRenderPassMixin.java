package dev.allotrope.mixin.alloc_frame;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.frontend.FrontendRenderPass;
import dev.allotrope.render.PooledUniformMap;
import java.util.HashMap;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replaces {@link FrontendRenderPass#uniforms}'s per-pass {@link HashMap} with a pooled {@link PooledUniformMap},
 * eliminating {@code HashMap}, {@code HashMap$Node[]}, and {@code HashMap$Node} allocations on every render pass.
 */
@Mixin(FrontendRenderPass.class)
public abstract class FrontendRenderPassMixin {
    @Unique
    private static @Nullable PooledUniformMap allotrope$cachedUniforms;

    @Shadow
    @Final
    protected HashMap<String, Object> uniforms;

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
}
