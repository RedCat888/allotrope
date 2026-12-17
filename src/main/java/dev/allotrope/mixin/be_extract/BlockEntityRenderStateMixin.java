package dev.allotrope.mixin.be_extract;

import dev.allotrope.render.BeLightHelper;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockAndLightGetter;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * {@code BlockEntityRenderState.extractBase} calls {@code LightCoordsUtil.getLightCoords(level, pos)}, which looks up
 * {@code level.getBlockState(pos)} (chunk + section + paletted container lookup: ~4.4% of render thread in BE-heavy
 * scenes) even though the block entity already caches its current {@code BlockState} (updated synchronously by
 * {@code LevelChunk.setBlockState} and {@code LevelChunk.setBlockEntity}). Passing {@code blockEntity.getBlockState()}
 * directly (with a fallback when {@code blockEntity.isRemoved()}) avoids the redundant world lookup.
 */
@Mixin(BlockEntityRenderState.class)
public abstract class BlockEntityRenderStateMixin {
    @Redirect(method = "extractBase",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/util/LightCoordsUtil;getLightCoords(Lnet/minecraft/world/level/BlockAndLightGetter;Lnet/minecraft/core/BlockPos;)I"))
    private static int allotrope$getLightCoords(
            BlockAndLightGetter level,
            BlockPos pos,
            BlockEntity blockEntity,
            BlockEntityRenderState state,
            ModelFeatureRenderer.@Nullable CrumblingOverlay breakProgress
    ) {
        return BeLightHelper.getLightCoords(level, pos, blockEntity);
    }
}
