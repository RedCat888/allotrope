package dev.allotrope.mixin.fast_startup;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.LoadingOverlay;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Removes the artificial 2000 ms fade-out wait (and 1000 ms reload fade-in gate) in {@link LoadingOverlay} once
 * resource loading has completed and {@code onFinish} has run.
 */
@Mixin(LoadingOverlay.class)
public abstract class LoadingOverlayMixin {
    @Unique
    private static final boolean ALLOTROPE_FAST_FADE = !"false".equals(System.getProperty("allotrope.startup.fast_fade"));

    @Shadow
    @Final
    private Minecraft minecraft;

    @Shadow
    private long fadeOutStart;

    @Inject(method = "isReadyToFadeOut", at = @At("HEAD"), cancellable = true)
    private void allotrope$readyImmediately(CallbackInfoReturnable<Boolean> cir) {
        if (ALLOTROPE_FAST_FADE) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "tick", at = @At("TAIL"))
    private void allotrope$dismissOnFinish(CallbackInfo ci) {
        if (ALLOTROPE_FAST_FADE && this.fadeOutStart > -1L) {
            this.minecraft.gui.setOverlay(null);
        }
    }
}
