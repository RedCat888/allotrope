package dev.allotrope.render;

import static org.junit.jupiter.api.Assertions.*;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.level.BlockAndLightGetter;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.FurnaceBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.CampfireBlockEntity;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class BeLightHelperTest {
    @BeforeAll
    static void bootMinecraftRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void furnaceAndCampfireStateTransitionsMatchVanillaLightCoords() {
        BlockPos pos = new BlockPos(4, 71, 8);

        // Furnace lit <-> unlit (emission 0 <-> 13)
        BlockState furnaceUnlit = Blocks.FURNACE.defaultBlockState().setValue(FurnaceBlock.LIT, false);
        BlockState furnaceLit = Blocks.FURNACE.defaultBlockState().setValue(FurnaceBlock.LIT, true);
        assertEquals(0, furnaceUnlit.getLightEmission());
        assertEquals(13, furnaceLit.getLightEmission());

        StubLightGetter level = new StubLightGetter(furnaceUnlit, 2, 10);
        FurnaceBlockEntity furnace = new FurnaceBlockEntity(pos, furnaceUnlit);
        assertFastMatchesVanilla(level, pos, furnace, 2, 10);

        // Simulate LevelChunk.setBlockState updating both chunk state and BE cached state
        level.state = furnaceLit;
        furnace.setBlockState(furnaceLit);
        assertFastMatchesVanilla(level, pos, furnace, 13, 10);

        level.state = furnaceUnlit;
        furnace.setBlockState(furnaceUnlit);
        assertFastMatchesVanilla(level, pos, furnace, 2, 10);

        // Campfire lit <-> unlit (emission 0 <-> 15; CampfireRenderer actively calls extractBase)
        BlockState campfireUnlit = Blocks.CAMPFIRE.defaultBlockState().setValue(CampfireBlock.LIT, false);
        BlockState campfireLit = Blocks.CAMPFIRE.defaultBlockState().setValue(CampfireBlock.LIT, true);
        assertEquals(0, campfireUnlit.getLightEmission());
        assertEquals(15, campfireLit.getLightEmission());

        level.state = campfireUnlit;
        level.blockBrightness = 0;
        level.skyBrightness = 0;
        CampfireBlockEntity campfire = new CampfireBlockEntity(pos, campfireUnlit);
        assertFastMatchesVanilla(level, pos, campfire, 0, 0);

        level.state = campfireLit;
        campfire.setBlockState(campfireLit);
        assertFastMatchesVanilla(level, pos, campfire, 15, 0);

        level.state = campfireUnlit;
        campfire.setBlockState(campfireUnlit);
        assertFastMatchesVanilla(level, pos, campfire, 0, 0);
    }

    @Test
    void removedBlockEntityFallsBackToWorldState() {
        BlockPos pos = new BlockPos(10, 71, 10);
        BlockState campfireUnlit = Blocks.CAMPFIRE.defaultBlockState().setValue(CampfireBlock.LIT, false);
        CampfireBlockEntity campfire = new CampfireBlockEntity(pos, campfireUnlit);

        // Block replaced with glowstone (emission 15) while old BE reference lingers for 1 frame
        StubLightGetter level = new StubLightGetter(Blocks.GLOWSTONE.defaultBlockState(), 0, 0);
        campfire.setRemoved();

        int fast = BeLightHelper.getLightCoords(level, pos, campfire);
        assertEquals(1, level.getBlockStateCalls, "Removed BE must fall back to level.getBlockState");
        assertEquals(15, LightCoordsUtil.block(fast));
        assertEquals(LightCoordsUtil.getLightCoords(level, pos), fast);
    }

    @Test
    void candleCakesAreNotBlockEntities() {
        assertFalse(Blocks.CANDLE_CAKE instanceof EntityBlock);
        assertFalse(EntityBlock.class.isAssignableFrom(Blocks.CANDLE_CAKE.getClass()));
    }

    private static void assertFastMatchesVanilla(StubLightGetter level, BlockPos pos, BlockEntity be,
                                                 int expectedBlockLight, int expectedSkyLight) {
        level.getBlockStateCalls = 0;
        int fast = BeLightHelper.getLightCoords(level, pos, be);
        assertEquals(0, level.getBlockStateCalls, "Active BE should not call level.getBlockState");
        int vanilla = LightCoordsUtil.getLightCoords(level, pos);
        assertEquals(1, level.getBlockStateCalls);
        assertEquals(vanilla, fast);
        assertEquals(expectedBlockLight, LightCoordsUtil.block(fast));
        assertEquals(expectedSkyLight, LightCoordsUtil.sky(fast));
    }

    private static final class StubLightGetter implements BlockAndLightGetter {
        BlockState state;
        int blockBrightness;
        int skyBrightness;
        int getBlockStateCalls;

        StubLightGetter(BlockState state, int blockBrightness, int skyBrightness) {
            this.state = state;
            this.blockBrightness = blockBrightness;
            this.skyBrightness = skyBrightness;
        }

        @Override
        public int getBrightness(LightLayer layer, BlockPos pos) {
            return layer == LightLayer.SKY ? skyBrightness : blockBrightness;
        }

        @Override
        public LevelLightEngine getLightEngine() {
            throw new UnsupportedOperationException();
        }

        @Override
        public BlockEntity getBlockEntity(BlockPos pos) {
            return null;
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            getBlockStateCalls++;
            return state;
        }

        @Override
        public FluidState getFluidState(BlockPos pos) {
            return state.getFluidState();
        }

        @Override
        public int getHeight() {
            return 384;
        }

        @Override
        public int getMinY() {
            return -64;
        }
    }
}
