package dev.allotrope.mixin.entity_extract;

import dev.allotrope.util.LightEpoch;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.LightLayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Bumps {@link LightEpoch} whenever a client lighting section changes. */
@Mixin(ClientChunkCache.class)
public abstract class ClientChunkCacheLightMixin {
    @Inject(method = "onLightUpdate", at = @At("HEAD"))
    private void allotrope$onLightUpdate(LightLayer layer, SectionPos pos, CallbackInfo ci) {
        LightEpoch.bump();
    }
}
