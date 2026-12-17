package dev.allotrope.mixin.static_be;

import dev.allotrope.render.staticbe.StaticBeRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.SkullBlock;
import net.minecraft.world.level.block.entity.SkullBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Switches powered dragon/piglin skulls between static GPU geometry and dynamic animation. */
@Mixin(SkullBlockEntity.class)
public abstract class SkullBlockEntityStaticBeMixin {
    @Inject(method = "animation", at = @At("HEAD"))
    private static void allotrope$animation(Level level, BlockPos pos, BlockState state, SkullBlockEntity entity, CallbackInfo ci) {
        if (level.isClientSide()) {
            boolean powered = state.getValueOrElse(SkullBlock.POWERED, false);
            if (powered != entity.isAnimating) {
                StaticBeRenderer.markBlockDirty(pos);
            }
        }
    }
}
