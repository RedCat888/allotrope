package dev.allotrope.mixin.hud_cache;

import java.util.Deque;
import java.util.List;
import net.minecraft.client.gui.components.toasts.NowPlayingToast;
import net.minecraft.client.gui.components.toasts.Toast;
import net.minecraft.client.gui.components.toasts.ToastManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ToastManager.class)
public interface ToastManagerAccess {
    @Accessor("visibleToasts") List<?> allotrope$visibleToasts();
    @Accessor("queued") Deque<Toast> allotrope$queued();
    @Accessor("nowPlayingToast") ToastManager.ToastInstance<NowPlayingToast> allotrope$nowPlayingToast();
}
