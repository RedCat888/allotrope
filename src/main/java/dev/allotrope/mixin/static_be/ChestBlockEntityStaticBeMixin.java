package dev.allotrope.mixin.static_be;

import dev.allotrope.render.staticbe.StaticBeRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.ChestLidController;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Switches chests seamlessly between static GPU geometry and dynamic lid animation. */
@Mixin(ChestBlockEntity.class)
public abstract class ChestBlockEntityStaticBeMixin {
    @Inject(method = "triggerEvent", at = @At("RETURN"))
    private void allotrope$triggerEvent(int b0, int b1, CallbackInfoReturnable<Boolean> cir) {
        if (b0 == 1 && b1 > 0) {
            ChestBlockEntity self = (ChestBlockEntity) (Object) this;
            Level level = self.getLevel();
            if (level != null && level.isClientSide()) {
                StaticBeRenderer.markBlockDirty(self.getBlockPos());
            }
        }
    }

    @Inject(method = "lidAnimateTick", at = @At("HEAD"))
    private static void allotrope$lidAnimateTick(Level level, BlockPos pos, BlockState state, ChestBlockEntity entity, CallbackInfo ci) {
        if (level.isClientSide()) {
            ChestLidController ctrl = entity.chestLidController;
            if (!ctrl.shouldBeOpen && ctrl.openness == 0.0F && ctrl.oOpenness != 0.0F) {
                StaticBeRenderer.markBlockDirty(pos);
            }
        }
    }
}
