package dev.allotrope.mixin.thread_priority;

import dev.allotrope.cpu.ThreadPriorityControl;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public abstract class MinecraftThreadPrioMixin {
    @Inject(method = "<init>", at = @At("TAIL"))
    private void allotrope$boostRenderThread(CallbackInfo ci) {
        ThreadPriorityControl.applyCurrent("Render", ThreadPriorityControl.RENDER_PRIORITY);
    }
}
