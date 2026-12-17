package dev.allotrope.mixin.static_be;

import dev.allotrope.render.staticbe.StaticBeRenderer;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Invalidates a section when block-entity NBT data arrives (e.g. sign edits, pot sherds, skull profiles). */
@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerStaticBeMixin {
    @Inject(method = "handleBlockEntityData", at = @At("RETURN"))
    private void allotrope$handleBlockEntityData(ClientboundBlockEntityDataPacket packet, CallbackInfo ci) {
        StaticBeRenderer.markBlockDirty(packet.getPos());
    }
}
