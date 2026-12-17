package dev.allotrope.mixin.hud_cache;

import dev.allotrope.render.HudCache;
import java.util.List;
import java.util.Map;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.renderer.StagedVertexBuffer;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.minecraft.util.profiling.Profiler;
import net.minecraft.util.profiling.ProfilerFiller;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Retains uploaded GPU HUD buffers across unchanged intra-tick frames and replays {@link #draw()}
 * directly without rebuilding or re-uploading HUD meshes.
 */
@Mixin(GuiRenderer.class)
public abstract class GuiRendererCacheMixin {
    @Shadow @Final private GuiRenderState renderState;
    @Shadow @Final private List<?> draws;
    @Shadow @Final private StagedVertexBuffer vertexBuffer;
    @Shadow @Final private Map<?, ?> oversizedItemRenderers;
    @Shadow private int firstDrawIndexAfterBlur;

    @Shadow protected abstract void draw();
    @Shadow protected abstract void clearUnusedOversizedItemRenderers();

    @Unique private boolean allotrope$retained;

    @Unique
    private void allotrope$releaseRetained() {
        this.allotrope$retained = false;
        HudCache.clearRetainedFlag();
        this.vertexBuffer.endDraw();
        this.vertexBuffer.endFrame();
        this.draws.clear();
        this.firstDrawIndexAfterBlur = Integer.MAX_VALUE;
        this.clearUnusedOversizedItemRenderers();
    }

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void allotrope$replayOrRelease(CallbackInfo ci) {
        if (!this.allotrope$retained) {
            return;
        }
        if (HudCache.isReplayFrame() && !this.draws.isEmpty()) {
            ProfilerFiller profiler = Profiler.get();
            profiler.push("draw");
            this.draw();
            profiler.pop();
            ci.cancel();
            return;
        }
        this.allotrope$releaseRetained();
    }

    @Inject(
            method = "render",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/StagedVertexBuffer;endDraw()V"
            ),
            cancellable = true
    )
    private void allotrope$retainBuffers(CallbackInfo ci) {
        if (HudCache.shouldRetain()
                && this.renderState.panoramaRenderState == null
                && this.firstDrawIndexAfterBlur == this.draws.size()
                && !this.draws.isEmpty()
                && this.oversizedItemRenderers.isEmpty()) {
            this.allotrope$retained = true;
            HudCache.markRetained();
            Profiler.get().pop();
            ci.cancel();
        }
    }

    @Inject(method = "invalidateItemAtlas", at = @At("HEAD"))
    private void allotrope$onAtlasInvalidate(CallbackInfo ci) {
        HudCache.invalidate();
    }

    @Inject(method = "close", at = @At("HEAD"))
    private void allotrope$onClose(CallbackInfo ci) {
        this.allotrope$retained = false;
        HudCache.invalidate();
    }
}
