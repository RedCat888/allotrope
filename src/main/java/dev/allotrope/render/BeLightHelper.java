package dev.allotrope.render;

import dev.allotrope.Allotrope;
import net.minecraft.core.BlockPos;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.level.BlockAndLightGetter;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Fast light-coordinate lookup for {@link BlockEntity} extraction using the block entity's cached {@link BlockState},
 * falling back to {@code level.getBlockState(pos)} when the block entity has been marked removed (e.g. during the
 * 1-frame async chunk-rebuild window after a block is broken or replaced).
 */
public final class BeLightHelper {
    private static final boolean VERIFY = Boolean.getBoolean("allotrope.be_extract.verify");
    private static boolean loggedMismatch;

    private BeLightHelper() {
    }

    public static int getLightCoords(BlockAndLightGetter level, BlockPos pos, BlockEntity blockEntity) {
        int fast = blockEntity.isRemoved()
                ? LightCoordsUtil.getLightCoords(level, pos)
                : LightCoordsUtil.getLightCoords(LightCoordsUtil.BrightnessGetter.DEFAULT, level, blockEntity.getBlockState(), pos);
        if (VERIFY) {
            int exact = LightCoordsUtil.getLightCoords(level, pos);
            if (fast != exact && !loggedMismatch) {
                loggedMismatch = true;
                BlockState worldState = level.getBlockState(pos);
                Allotrope.LOG.error("[be_extract] light mismatch at {}: fast={} exact={} removed={} beState={} worldState={}",
                        pos, fast, exact, blockEntity.isRemoved(), blockEntity.getBlockState(), worldState);
            }
        }
        return fast;
    }
}
