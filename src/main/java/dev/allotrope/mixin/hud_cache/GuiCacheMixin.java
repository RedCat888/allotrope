package dev.allotrope.mixin.hud_cache;

import dev.allotrope.render.HudCache;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Skips redundant intra-tick 2D HUD extraction when {@link HudCache} holds a matching frame. */
@Mixin(Gui.class)
public abstract class GuiCacheMixin {
    @Shadow @Final private Minecraft minecraft;

    @Inject(method = "extractRenderState", at = @At("HEAD"), cancellable = true)
    private void allotrope$skipUnchangedHudExtract(DeltaTracker deltaTracker, boolean renderHud, boolean renderScreen, CallbackInfo ci) {
        if (HudCache.beginExtract(this.minecraft, (Gui) (Object) this, renderHud)) {
            ci.cancel();
        }
    }
}
