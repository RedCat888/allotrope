package dev.allotrope.mixin.static_be;

import dev.allotrope.render.staticbe.StaticBeRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Invalidates cached static BE sections when client block entities are added or removed directly on a chunk. */
@Mixin(LevelChunk.class)
public abstract class LevelChunkStaticBeMixin {
    @Shadow
    @Final
    private Level level;

    @Inject(method = "setBlockEntity", at = @At("RETURN"))
    private void allotrope$setBlockEntity(BlockEntity blockEntity, CallbackInfo ci) {
        if (this.level.isClientSide()) {
            StaticBeRenderer.markBlockDirty(blockEntity.getBlockPos());
        }
    }

    @Inject(method = "removeBlockEntity", at = @At("RETURN"))
    private void allotrope$removeBlockEntity(BlockPos pos, CallbackInfo ci) {
        if (this.level.isClientSide()) {
            StaticBeRenderer.markBlockDirty(pos);
        }
    }
}
