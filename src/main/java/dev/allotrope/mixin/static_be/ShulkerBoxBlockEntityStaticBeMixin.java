package dev.allotrope.mixin.static_be;

import dev.allotrope.render.staticbe.StaticBeRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Switches shulker boxes seamlessly between static GPU geometry and dynamic opening/closing animation. */
@Mixin(ShulkerBoxBlockEntity.class)
public abstract class ShulkerBoxBlockEntityStaticBeMixin {
    @Inject(method = "triggerEvent", at = @At("RETURN"))
    private void allotrope$triggerEvent(int b0, int b1, CallbackInfoReturnable<Boolean> cir) {
        if (b0 == 1 && b1 > 0) {
            ShulkerBoxBlockEntity self = (ShulkerBoxBlockEntity) (Object) this;
            Level level = self.getLevel();
            if (level != null && level.isClientSide()) {
                StaticBeRenderer.markBlockDirty(self.getBlockPos());
            }
        }
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private static void allotrope$tick(Level level, BlockPos pos, BlockState state, ShulkerBoxBlockEntity entity, CallbackInfo ci) {
        if (level.isClientSide() && entity.isClosed() && entity.getProgress(0.0F) != 0.0F && entity.getProgress(1.0F) == 0.0F) {
            StaticBeRenderer.markBlockDirty(pos);
        }
    }
}
