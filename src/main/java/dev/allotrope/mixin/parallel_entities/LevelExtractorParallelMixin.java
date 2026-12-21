package dev.allotrope.mixin.parallel_entities;

import dev.allotrope.render.instances.ParallelEntityPipeline;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Pre-warms entity worker threads at frame extract start and runs Stage 1 parallel entity visibility + extraction. */
@Mixin(value = LevelExtractor.class, priority = 1500)
public abstract class LevelExtractorParallelMixin {
    @Shadow @Final private Minecraft minecraft;
    @Shadow @Final private LevelRenderer levelRenderer;
    @Shadow private ClientLevel level;

    @Shadow public abstract boolean isEntityVisible(Entity entity, Frustum frustum, double camX, double camY, double camZ, float partialTick, long fadeInMillis);
    @Shadow private EntityRenderState extractEntity(Entity entity, float partialTick) {
        throw new AssertionError();
    }

    @Unique
    private final ParallelEntityPipeline.SerialEntityExtractor allotrope$serialFallback =
            new ParallelEntityPipeline.SerialEntityExtractor() {
                @Override
                public boolean isVisible(Entity e, Frustum frustum, double camX, double camY, double camZ, float partialTick, long fadeInMillis) {
                    return isEntityVisible(e, frustum, camX, camY, camZ, partialTick, fadeInMillis);
                }

                @Override
                public EntityRenderState extractOnly(Entity e, float partialTick) {
                    return extractEntity(e, partialTick);
                }
            };

    @Inject(method = "extract", at = @At("HEAD"))
    private void allotrope$prewarmWorkers(DeltaTracker deltaTracker, Camera camera, float partialTick, CallbackInfo ci) {
        ParallelEntityPipeline.prewarm();
    }

    @Inject(method = "extractVisibleEntities", at = @At("HEAD"), cancellable = true)
    private void allotrope$parallelExtractEntities(
            Camera camera, Frustum frustum, DeltaTracker deltaTracker, LevelRenderState levelRenderState, CallbackInfo ci
    ) {
        if (ParallelEntityPipeline.extractVisibleEntities(
                this.minecraft, this.level, this.levelRenderer, camera, frustum, deltaTracker, levelRenderState,
                this.allotrope$serialFallback)) {
            ci.cancel();
        }
    }

    @Inject(method = "extractVisibleEntities", at = @At("RETURN"))
    private void allotrope$launchDeferredAfterSerialExtract(
            Camera camera, Frustum frustum, DeltaTracker deltaTracker, LevelRenderState levelRenderState, CallbackInfo ci
    ) {
        ParallelEntityPipeline.maybeLaunchDeferredAfterSerialExtract(levelRenderState);
    }
}
