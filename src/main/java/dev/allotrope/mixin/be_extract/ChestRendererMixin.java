package dev.allotrope.mixin.be_extract;

import net.minecraft.client.renderer.blockentity.ChestRenderer;
import net.minecraft.client.renderer.blockentity.state.ChestRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.DoubleBlockCombiner;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Every frame, every visible chest re-resolves its double-chest partner through
 * {@code DoubleBlockCombiner.combineWithNeigbour}, which starts by fetching the block entity at the chest's own position
 * from the level (chunk lookup + block-entity map). For a single chest the result only ever feeds the lid openness, and
 * every vanilla branch resolves it to the openness of the block entity being rendered (the level's entity at that
 * position is that same object; if it is missing, vanilla falls back to the rendered entity). So single chests skip the
 * level lookup. Double chests keep the vanilla path (they need the partner's openness and brightness).
 * Profiled: {@code ChestBlock.combine} was 7% of the render thread in a 5,100-chest hall.
 */
@Mixin(ChestRenderer.class)
public abstract class ChestRendererMixin {
    @Redirect(method = "extractRenderState(Lnet/minecraft/world/level/block/entity/BlockEntity;Lnet/minecraft/client/renderer/blockentity/state/ChestRenderState;FLnet/minecraft/world/phys/Vec3;Lnet/minecraft/client/renderer/feature/ModelFeatureRenderer$CrumblingOverlay;)V",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/level/block/ChestBlock;combine(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Z)Lnet/minecraft/world/level/block/DoubleBlockCombiner$NeighborCombineResult;"))
    private DoubleBlockCombiner.NeighborCombineResult<? extends ChestBlockEntity> allotrope$combine(
            ChestBlock block, BlockState state, Level level, BlockPos pos, boolean ignoreBlocked,
            BlockEntity blockEntity, ChestRenderState renderState, float partialTicks, Vec3 cameraPosition,
            ModelFeatureRenderer.CrumblingOverlay breakProgress) {
        if (ignoreBlocked && blockEntity instanceof ChestBlockEntity chest && state.getValue(ChestBlock.TYPE) == ChestType.SINGLE) {
            return new DoubleBlockCombiner.NeighborCombineResult.Single<>(chest);
        }
        return block.combine(state, level, pos, ignoreBlocked);
    }
}
