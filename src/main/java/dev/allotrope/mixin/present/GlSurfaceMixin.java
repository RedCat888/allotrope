package dev.allotrope.mixin.present;

import com.mojang.renderpearl.api.device.GpuSurface;
import com.mojang.renderpearl.backend.opengl.GlSurface;
import dev.allotrope.Allotrope;
import java.nio.IntBuffer;
import org.lwjgl.sdl.SDLVideo;
import org.lwjgl.system.MemoryStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GlSurface.class)
public abstract class GlSurfaceMixin {
    @Inject(method = "configure", at = @At("TAIL"))
    private void allotrope$logGlConfigure(GpuSurface.Configuration config, CallbackInfo ci) {
        int actualInterval = -999;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer ptr = stack.callocInt(1);
            if (SDLVideo.SDL_GL_GetSwapInterval(ptr)) {
                actualInterval = ptr.get(0);
            }
        }
        Allotrope.LOG.info("[present/gl] configured {}x{} mode={} actualSwapInterval={}",
                config.width(), config.height(), config.presentMode(), actualInterval);
    }
}
