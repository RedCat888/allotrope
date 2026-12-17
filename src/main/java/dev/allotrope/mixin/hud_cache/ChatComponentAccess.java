package dev.allotrope.mixin.hud_cache;

import java.util.List;
import net.minecraft.client.gui.components.ChatComponent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ChatComponent.class)
public interface ChatComponentAccess {
    @Accessor("trimmedMessages") List<?> allotrope$trimmedMessages();
}
