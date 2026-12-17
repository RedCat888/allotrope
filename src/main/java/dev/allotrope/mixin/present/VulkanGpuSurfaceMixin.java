package dev.allotrope.mixin.present;

import com.mojang.renderpearl.api.device.GpuSurface;
import com.mojang.renderpearl.backend.vulkan.VulkanGpuSurface;
import dev.allotrope.Allotrope;
import dev.allotrope.render.PresentControl;
import it.unimi.dsi.fastutil.longs.LongList;
import org.lwjgl.vulkan.VkSurfaceCapabilitiesKHR;
import org.lwjgl.vulkan.VkSwapchainCreateInfoKHR;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(VulkanGpuSurface.class)
public abstract class VulkanGpuSurfaceMixin {
    @Shadow
    @Final
    private LongList swapchainImages;

    @Unique
    private int allotrope$minImages;

    @Unique
    private int allotrope$maxImages;

    @Redirect(
            method = "configure",
            at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/VkSurfaceCapabilitiesKHR;minImageCount()I")
    )
    private int allotrope$captureCapabilities(VkSurfaceCapabilitiesKHR caps) {
        this.allotrope$minImages = caps.minImageCount();
        this.allotrope$maxImages = caps.maxImageCount();
        return this.allotrope$minImages;
    }

    @Redirect(
            method = "configure",
            at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/VkSwapchainCreateInfoKHR;minImageCount(I)Lorg/lwjgl/vulkan/VkSwapchainCreateInfoKHR;")
    )
    private VkSwapchainCreateInfoKHR allotrope$vkMinImageCount(VkSwapchainCreateInfoKHR info, int count) {
        int chosen = PresentControl.VK_IMAGES > 0 ? Math.max(count, PresentControl.VK_IMAGES) : count;
        if (this.allotrope$maxImages > 0 && chosen > this.allotrope$maxImages) {
            chosen = this.allotrope$maxImages;
        }
        return info.minImageCount(chosen);
    }

    @Inject(method = "configure", at = @At("TAIL"))
    private void allotrope$logConfigure(GpuSurface.Configuration config, CallbackInfo ci) {
        Allotrope.LOG.info("[present/vk] configured {}x{} mode={} swapchainImages={} (caps min={} max={})",
                config.width(), config.height(), config.presentMode(), this.swapchainImages.size(),
                this.allotrope$minImages, this.allotrope$maxImages);
    }
}
