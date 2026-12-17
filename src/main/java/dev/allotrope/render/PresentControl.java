package dev.allotrope.render;

import com.mojang.renderpearl.api.device.GpuSurface;
import dev.allotrope.Allotrope;
import java.util.Collection;
import java.util.Locale;

/**
 * Controls presentation / swapchain behavior when VSync is disabled.
 *
 * <p>System properties (for experiments and user overrides):
 * <ul>
 *   <li>{@code -Dallotrope.present.dxgi=auto|true|false} — prefer DXGI/D3D12 interop swapchain on Vulkan/Windows.</li>
 *   <li>{@code -Dallotrope.present.mode=auto|mailbox|immediate|fifo|fifo_relaxed} — present mode when VSync is off.</li>
 *   <li>{@code -Dallotrope.present.dxgi_mailbox=sync0|tearing|restart} — DXGI Present() args for MAILBOX mode.</li>
 *   <li>{@code -Dallotrope.present.dxgi_sync=true|false} — fix D3D12 interop blit-target and allocator fence sync.</li>
 *   <li>{@code -Dallotrope.present.vk_images=N} — override Vulkan swapchain minImageCount (0 = vanilla default 3).</li>
 * </ul>
 */
public final class PresentControl {
    public static final String BACKEND_OVERRIDE = prop("allotrope.present.backend", "auto");
    public static final String DXGI_OVERRIDE = prop("allotrope.present.dxgi", "auto");
    public static final String MODE_OVERRIDE = prop("allotrope.present.mode", "auto");
    public static final String DXGI_MAILBOX_MODE = prop("allotrope.present.dxgi_mailbox", "sync0");
    public static final boolean DXGI_SYNC = Boolean.parseBoolean(System.getProperty("allotrope.present.dxgi_sync", "true"));
    public static final int VK_IMAGES = Integer.getInteger("allotrope.present.vk_images", 0);

    private PresentControl() {
    }

    private static String prop(String key, String def) {
        String v = System.getProperty(key);
        return v == null ? def : v.trim().toLowerCase(Locale.ROOT);
    }

    public static boolean resolveDxgi(boolean vanillaDxgi, boolean dxgiSupported) {
        if (!dxgiSupported) {
            return false;
        }
        return switch (DXGI_OVERRIDE) {
            case "true" -> true;
            case "false" -> false;
            default -> vanillaDxgi;
        };
    }

    public static GpuSurface.PresentMode chooseNoVsyncMode(Collection<GpuSurface.PresentMode> supported, boolean isDxgi) {
        GpuSurface.PresentMode forced = switch (MODE_OVERRIDE) {
            case "mailbox" -> GpuSurface.PresentMode.MAILBOX;
            case "immediate" -> GpuSurface.PresentMode.IMMEDIATE;
            case "fifo" -> GpuSurface.PresentMode.FIFO;
            case "fifo_relaxed" -> GpuSurface.PresentMode.FIFO_RELAXED;
            default -> null;
        };
        if (forced != null) {
            if (supported.contains(forced)) {
                return forced;
            }
            Allotrope.LOG.warn("[present] requested mode {} not in supported {}", forced, supported);
        }
        // Prefer MAILBOX (tear-free, uncapped) when supported, else IMMEDIATE, else FIFO.
        if (supported.contains(GpuSurface.PresentMode.MAILBOX)) {
            return GpuSurface.PresentMode.MAILBOX;
        }
        if (supported.contains(GpuSurface.PresentMode.IMMEDIATE)) {
            return GpuSurface.PresentMode.IMMEDIATE;
        }
        return GpuSurface.PresentMode.getSupportedVsyncMode(supported, false);
    }
}
