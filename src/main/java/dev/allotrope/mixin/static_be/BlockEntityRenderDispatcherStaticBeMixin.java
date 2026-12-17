package dev.allotrope.mixin.static_be;

import dev.allotrope.render.staticbe.StaticBeRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.server.packs.resources.ResourceManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Clears cached static BE geometry on resource pack reload (atlases, models, or fonts may have changed). */
@Mixin(BlockEntityRenderDispatcher.class)
public abstract class BlockEntityRenderDispatcherStaticBeMixin {
    @Inject(method = "onResourceManagerReload", at = @At("HEAD"))
    private void allotrope$onReload(ResourceManager resourceManager, CallbackInfo ci) {
        StaticBeRenderer.clear();
    }
}
