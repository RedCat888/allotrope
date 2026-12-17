package dev.allotrope.mixin.static_be;

import dev.allotrope.render.staticbe.StaticBeRenderer;
import java.util.Iterator;
import java.util.List;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Vanilla (non-Sodium) block-entity extraction and dirty-section invalidation hook for {@link StaticBeRenderer}.
 * Skipped when Sodium is loaded (see {@link SodiumWorldRendererStaticBeMixin}).
 */
@Mixin(LevelExtractor.class)
public abstract class LevelExtractorStaticBeMixin {
    @Shadow
    private @Nullable ClientLevel level;

    @Shadow
    @Final
    private LevelRenderer levelRenderer;

    @Inject(method = "extractVisibleBlockEntities", at = @At("HEAD"))
    private void allotrope$beginExtract(Camera camera, float deltaPartialTick, LevelRenderState levelRenderState, CallbackInfo ci) {
        ClientLevel lvl = this.level;
        StaticBeRenderer.beginExtract(
                camera.position(),
                lvl,
                this.levelRenderer.blockEntityRenderDispatcher(),
                lvl != null ? lvl.destructionProgress() : null
        );
    }

    @Redirect(method = "extractVisibleBlockEntities",
            at = @At(value = "INVOKE", target = "Ljava/util/List;iterator()Ljava/util/Iterator;"))
    private Iterator<BlockEntity> allotrope$visitSection(List<BlockEntity> renderableBlockEntities) {
        return StaticBeRenderer.visitVanillaSection(renderableBlockEntities);
    }

    @Inject(method = "setSectionDirty(IIIZ)V", at = @At("HEAD"))
    private void allotrope$setSectionDirty(int sectionX, int sectionY, int sectionZ, boolean playerChanged, CallbackInfo ci) {
        StaticBeRenderer.markSectionDirty(sectionX, sectionY, sectionZ);
    }

    @Inject(method = "setLevel", at = @At("HEAD"))
    private void allotrope$setLevel(@Nullable ClientLevel level, CallbackInfo ci) {
        StaticBeRenderer.clear();
    }

    @Inject(method = "allChanged", at = @At("HEAD"))
    private void allotrope$allChanged(CallbackInfo ci) {
        StaticBeRenderer.clear();
    }
}
