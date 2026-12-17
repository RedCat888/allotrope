package dev.allotrope.mixin.static_be;

import dev.allotrope.render.staticbe.StaticBeRenderer;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.BlockDestructionProgress;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Invalidates cached static BE sections on block-breaking overlay changes and chunk unloads. */
@Mixin(ClientLevel.class)
public abstract class ClientLevelStaticBeMixin {
    @Inject(method = "destroyBlockProgress", at = @At("RETURN"))
    private void allotrope$destroyBlockProgress(int id, BlockPos pos, int progress, CallbackInfo ci) {
        StaticBeRenderer.markBlockDirty(pos);
    }

    @Inject(method = "removeProgress", at = @At("HEAD"))
    private void allotrope$removeProgress(BlockDestructionProgress progress, CallbackInfo ci) {
        if (progress != null) {
            StaticBeRenderer.markBlockDirty(progress.getPos());
        }
    }

    @Inject(method = "unload", at = @At("HEAD"))
    private void allotrope$unloadChunk(LevelChunk chunk, CallbackInfo ci) {
        ClientLevel self = (ClientLevel) (Object) this;
        StaticBeRenderer.unloadChunk(chunk.getPos().x(), chunk.getPos().z(), self.getMinSectionY(), self.getMaxSectionY());
    }
}
