package dev.allotrope.mixin.thread_priority;

import dev.allotrope.cpu.ThreadPriorityControl;
import net.minecraft.client.server.IntegratedServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(IntegratedServer.class)
public abstract class IntegratedServerThreadPrioMixin {
    @Inject(method = "initServer", at = @At("HEAD"))
    private void allotrope$adjustIntegratedServerPriority(CallbackInfoReturnable<Boolean> cir) {
        ThreadPriorityControl.applyCurrent("IntegratedServer", ThreadPriorityControl.SERVER_PRIORITY);
    }
}
