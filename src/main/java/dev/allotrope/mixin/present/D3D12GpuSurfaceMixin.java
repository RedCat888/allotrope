package dev.allotrope.mixin.present;

import com.mojang.renderpearl.api.device.GpuSurface;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.backend.api.CommandEncoderBackend;
import com.mojang.renderpearl.backend.vulkan.D3D12GpuSurface;
import com.mojang.renderpearl.backend.vulkan.VulkanCommandEncoder;
import com.mojang.renderpearl.util.dx.DXConst;
import com.mojang.renderpearl.util.dx.DXUtils;
import com.mojang.renderpearl.util.dx.d3d12.D3D12CommandAllocator;
import com.mojang.renderpearl.util.dx.d3d12.D3D12CommandQueue;
import com.mojang.renderpearl.util.dx.d3d12.D3D12Fence;
import com.mojang.renderpearl.util.dx.d3d12.D3D12GraphicsCommandList;
import com.mojang.renderpearl.util.dx.dxgi.DXGISwapchain3;
import dev.allotrope.Allotrope;
import dev.allotrope.render.PresentControl;
import org.jspecify.annotations.Nullable;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Fixes two issues in Minecraft 26.4's experimental {@link D3D12GpuSurface}:
 * <ol>
 *   <li>MAILBOX presentation called {@code swapchain.present(1, DXGI_PRESENT_RESTART)} with {@code SyncInterval=1},
 *       which blocks on VBlank (capping FPS to monitor refresh). Under {@code DXGI_SWAP_EFFECT_FLIP_DISCARD},
 *       {@code present(0, 0)} is true tear-free uncapped mailbox presentation.</li>
 *   <li>Synchronization in {@code blitModeActive}: vanilla resets {@code D3D12CommandAllocator} without waiting for
 *       the prior D3D12 copy on that allocator to finish, and allows Vulkan to overwrite the single shared
 *       {@code d3dBlitTarget} before D3D12 finishes copying from it. We close the newly-created command list once
 *       and track D3D12 completion on the shared timeline fence so both Vulkan blit-target reuse and D3D12 allocator
 *       resets are strictly ordered even at 1000+ FPS.</li>
 * </ol>
 */
@Mixin(D3D12GpuSurface.class)
public abstract class D3D12GpuSurfaceMixin {
    @Shadow
    @Final
    private boolean allowTearing;

    @Shadow
    private GpuSurface.PresentMode mode;

    @Shadow
    private boolean blitModeActive;

    @Shadow
    @Final
    private D3D12CommandQueue commandQueue;

    @Shadow
    @Final
    private D3D12Fence fence;

    @Shadow
    private long fenceValue;

    @Shadow
    @Final
    private long vkImportedSemaphore;

    @Shadow
    private @Nullable D3D12GraphicsCommandList commandList;

    @Unique
    private final long[] allotrope$slotFence = new long[3];

    @Unique
    private long allotrope$lastBlitFence;

    @Unique
    private int allotrope$currentSlot;

    @Unique
    private @Nullable D3D12GraphicsCommandList allotrope$closedInitCmdList;

    @Inject(method = "destroySwapchain", at = @At("TAIL"))
    private void allotrope$resetSyncState(CallbackInfo ci) {
        this.allotrope$slotFence[0] = 0L;
        this.allotrope$slotFence[1] = 0L;
        this.allotrope$slotFence[2] = 0L;
        this.allotrope$lastBlitFence = 0L;
        this.allotrope$closedInitCmdList = null;
    }

    @Inject(method = "configure", at = @At("TAIL"))
    private void allotrope$onConfigure(GpuSurface.Configuration config, CallbackInfo ci) {
        if (PresentControl.DXGI_SYNC && this.commandList != null && this.commandList != this.allotrope$closedInitCmdList) {
            // CreateCommandList returns the list in the open/recording state; close it once before first reset().
            this.commandList.end();
            this.allotrope$closedInitCmdList = this.commandList;
        }
        Allotrope.LOG.info("[present/dxgi] configured {}x{} mode={} allowTearing={} blitMode={} syncFix={}",
                config.width(), config.height(), config.presentMode(), this.allowTearing, this.blitModeActive,
                PresentControl.DXGI_SYNC);
    }

    @Redirect(
            method = "blitFromTexture",
            at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/util/dx/dxgi/DXGISwapchain3;currentBackBufferIndex()I")
    )
    private int allotrope$captureBackBufferIndex(DXGISwapchain3 swapchain) {
        int idx = swapchain.currentBackBufferIndex();
        this.allotrope$currentSlot = idx;
        return idx;
    }

    @Redirect(
            method = "blitFromTexture",
            at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/backend/vulkan/VulkanCommandEncoder;execute(Lorg/lwjgl/vulkan/VkCommandBuffer;)V")
    )
    private void allotrope$waitD3D12BeforeVkBlit(VulkanCommandEncoder encoder, VkCommandBuffer cmdBuf) {
        if (PresentControl.DXGI_SYNC && this.blitModeActive && this.allotrope$lastBlitFence > 0L) {
            // GPU-side wait (VK_PIPELINE_STAGE_2_TRANSFER_BIT = 4096) until D3D12 finishes reading d3dBlitTarget.
            encoder.waitSemaphore(this.vkImportedSemaphore, this.allotrope$lastBlitFence, 4096L);
        }
        encoder.execute(cmdBuf);
    }

    @Redirect(
            method = "blitFromTexture",
            at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/util/dx/d3d12/D3D12CommandAllocator;reset()I")
    )
    private int allotrope$waitSlotBeforeAllocatorReset(D3D12CommandAllocator allocator) {
        if (PresentControl.DXGI_SYNC && this.allotrope$currentSlot >= 0 && this.allotrope$currentSlot < this.allotrope$slotFence.length) {
            long prev = this.allotrope$slotFence[this.allotrope$currentSlot];
            if (prev > 0L) {
                DXUtils.crashIfFailure(this.fence.waitValue(prev));
            }
        }
        return allocator.reset();
    }

    @Inject(method = "blitFromTexture", at = @At("TAIL"))
    private void allotrope$signalD3D12Done(CommandEncoderBackend commandEncoder, GpuTextureView textureView, CallbackInfo ci) {
        if (PresentControl.DXGI_SYNC && this.blitModeActive) {
            long doneVal = ++this.fenceValue;
            DXUtils.crashIfFailure(this.commandQueue.signal(this.fence, doneVal));
            if (this.allotrope$currentSlot >= 0 && this.allotrope$currentSlot < this.allotrope$slotFence.length) {
                this.allotrope$slotFence[this.allotrope$currentSlot] = doneVal;
            }
            this.allotrope$lastBlitFence = doneVal;
        }
    }

    @Redirect(
            method = "present",
            at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/util/dx/dxgi/DXGISwapchain3;present(II)I")
    )
    private int allotrope$dxgiPresent(DXGISwapchain3 swapchain, int syncInterval, int flags) {
        if (this.mode == GpuSurface.PresentMode.MAILBOX) {
            return switch (PresentControl.DXGI_MAILBOX_MODE) {
                case "sync0" -> swapchain.present(0, 0); // Flip-discard SyncInterval=0 Flags=0: tear-free uncapped mailbox
                case "tearing" -> swapchain.present(0, this.allowTearing ? DXConst.DXGI_PRESENT_ALLOW_TEARING : 0);
                default -> swapchain.present(syncInterval, flags); // vanilla (1, DXGI_PRESENT_RESTART)
            };
        }
        return swapchain.present(syncInterval, flags);
    }
}
