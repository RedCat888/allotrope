package dev.allotrope.mixin.static_be;

import dev.allotrope.render.staticbe.StaticBeRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BellBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Switches bells seamlessly between static GPU geometry and dynamic ringing animation. */
@Mixin(BellBlockEntity.class)
public abstract class BellBlockEntityStaticBeMixin {
    @Inject(method = "triggerEvent", at = @At("RETURN"))
    private void allotrope$triggerEvent(int b0, int b1, CallbackInfoReturnable<Boolean> cir) {
        if (b0 == 1) {
            BellBlockEntity self = (BellBlockEntity) (Object) this;
            Level level = self.getLevel();
            if (level != null && level.isClientSide()) {
                StaticBeRenderer.markBlockDirty(self.getBlockPos());
            }
        }
    }

    @Inject(method = "onHit", at = @At("RETURN"))
    private void allotrope$onHit(Direction clickDirection, CallbackInfo ci) {
        BellBlockEntity self = (BellBlockEntity) (Object) this;
        Level level = self.getLevel();
        if (level != null && level.isClientSide()) {
            StaticBeRenderer.markBlockDirty(self.getBlockPos());
        }
    }

    @Inject(method = "clientTick", at = @At("HEAD"))
    private static void allotrope$clientTick(Level level, BlockPos pos, BlockState state, BellBlockEntity entity, CallbackInfo ci) {
        if (level.isClientSide() && entity.shaking && entity.ticks >= 49) {
            StaticBeRenderer.markBlockDirty(pos);
        }
    }
}
