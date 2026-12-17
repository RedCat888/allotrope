package dev.allotrope.mixin.hud_cache;

import net.minecraft.client.gui.components.toasts.Toast;
import net.minecraft.client.gui.components.toasts.ToastManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ToastManager.ToastInstance.class)
public interface ToastInstanceAccess {
    @Accessor("visiblePortion") float allotrope$visiblePortion();
    @Accessor("visibility") Toast.Visibility allotrope$visibility();
    @Accessor("firstSlotIndex") int allotrope$firstSlotIndex();
    @Accessor("toast") Toast allotrope$toast();
}
