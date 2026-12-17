package dev.allotrope.mixin.present;

import com.mojang.renderpearl.api.device.GpuBackend;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.device.GpuSurface;
import dev.allotrope.Allotrope;
import dev.allotrope.render.PresentControl;
import java.util.Collection;
import java.util.function.BooleanSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.PreferredGraphicsApi;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(Minecraft.class)
public abstract class MinecraftPresentMixin {
    @Shadow
    private GpuSurface windowSurface;

    @Redirect(
            method = "<init>",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/PreferredGraphicsApi;getBackendsToTry()[Lcom/mojang/renderpearl/api/device/GpuBackend;"
            )
    )
    private GpuBackend[] allotrope$overrideGraphicsBackend(PreferredGraphicsApi api) {
        PreferredGraphicsApi chosen = switch (PresentControl.BACKEND_OVERRIDE) {
            case "opengl", "gl" -> PreferredGraphicsApi.OPENGL;
            case "vulkan", "vk" -> PreferredGraphicsApi.VULKAN;
            default -> api;
        };
        if (chosen != api) {
            Allotrope.LOG.info("[present] overriding graphics backend {} -> {}", api, chosen);
        }
        return chosen.getBackendsToTry();
    }

    @Redirect(
            method = "<init>",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/mojang/renderpearl/api/device/GpuDevice;createSurface(JLjava/util/function/BooleanSupplier;Z)Lcom/mojang/renderpearl/api/device/GpuSurface;"
            )
    )
    private GpuSurface allotrope$createSurface(GpuDevice device, long windowHandle, BooleanSupplier isIconified, boolean dxgi) {
        boolean supported = device.getDeviceInfo().features().dxgiSurface();
        boolean useDxgi = PresentControl.resolveDxgi(dxgi, supported);
        GpuSurface surface = device.createSurface(windowHandle, isIconified, useDxgi);
        Allotrope.LOG.info("[present] created surface: dxgi={} (vanilla={}, supported={}) supportedModes={}",
                surface.isDXGI(), dxgi, supported, surface.supportedPresentModes());
        return surface;
    }

    @Redirect(
            method = "renderFrame",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/mojang/renderpearl/api/device/GpuSurface$PresentMode;getSupportedVsyncMode(Ljava/util/Collection;Z)Lcom/mojang/renderpearl/api/device/GpuSurface$PresentMode;"
            )
    )
    private GpuSurface.PresentMode allotrope$choosePresentMode(Collection<GpuSurface.PresentMode> supported, boolean vsync) {
        GpuSurface.PresentMode mode = vsync
                ? GpuSurface.PresentMode.getSupportedVsyncMode(supported, true)
                : PresentControl.chooseNoVsyncMode(supported, this.windowSurface != null && this.windowSurface.isDXGI());
        Allotrope.LOG.info("[present] configure presentMode={} (vsync={}, dxgi={}, supported={})",
                mode, vsync, this.windowSurface != null && this.windowSurface.isDXGI(), supported);
        return mode;
    }
}
