package dev.allotrope.mixin.static_be;

import dev.allotrope.render.staticbe.StaticBeRenderer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.DecoratedPotBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Switches decorated pots to dynamic rendering when triggered to wobble. */
@Mixin(DecoratedPotBlockEntity.class)
public abstract class DecoratedPotBlockEntityStaticBeMixin {
    @Inject(method = "triggerEvent", at = @At("RETURN"))
    private void allotrope$triggerEvent(int event, int data, CallbackInfoReturnable<Boolean> cir) {
        if (event == 1) {
            DecoratedPotBlockEntity self = (DecoratedPotBlockEntity) (Object) this;
            Level level = self.getLevel();
            if (level != null && level.isClientSide()) {
                StaticBeRenderer.markBlockDirty(self.getBlockPos());
            }
        }
    }
}
