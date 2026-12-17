package dev.allotrope.mixin.static_be;

import dev.allotrope.render.staticbe.StaticBeRenderer;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import java.util.SortedSet;
import net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.server.level.BlockDestructionProgress;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Sodium block-entity extraction and dirty-section invalidation hook for {@link StaticBeRenderer}.
 * Loaded only when Sodium is present.
 */
@Mixin(value = SodiumWorldRenderer.class, remap = false)
public abstract class SodiumWorldRendererStaticBeMixin {
    @Shadow
    private ClientLevel level;

    @Inject(method = "extractBlockEntities", at = @At("HEAD"))
    private void allotrope$beginExtract(
            Camera camera,
            float tickDelta,
            Long2ObjectMap<SortedSet<BlockDestructionProgress>> progression,
            LevelRenderState levelRenderState,
            CallbackInfo ci
    ) {
        StaticBeRenderer.beginExtract(
                camera.position(),
                this.level,
                Minecraft.getInstance().getBlockEntityRenderDispatcher(),
                progression
        );
    }

    @Redirect(method = "extractBlockEntities",
            at = @At(value = "INVOKE",
                    target = "Lnet/caffeinemc/mods/sodium/client/render/chunk/region/RenderRegion;getCulledBlockEntities(I)[Lnet/minecraft/world/level/block/entity/BlockEntity;"))
    private BlockEntity[] allotrope$visitSodiumSection(RenderRegion region, int sectionId) {
        BlockEntity[] all = region.getCulledBlockEntities(sectionId);
        if (all == null || all.length == 0) {
            return all;
        }
        return StaticBeRenderer.visitSodiumSection(all);
    }

    @Inject(method = "scheduleRebuildForChunk", at = @At("HEAD"))
    private void allotrope$scheduleRebuildForChunk(int x, int y, int z, boolean playerChanged, CallbackInfo ci) {
        StaticBeRenderer.markSectionDirty(x, y, z);
    }

    @Inject(method = "setLevel", at = @At("HEAD"))
    private void allotrope$setLevel(ClientLevel level, CallbackInfo ci) {
        StaticBeRenderer.clear();
    }

    @Inject(method = "reload", at = @At("HEAD"))
    private void allotrope$reload(CallbackInfo ci) {
        StaticBeRenderer.clear();
    }
}
