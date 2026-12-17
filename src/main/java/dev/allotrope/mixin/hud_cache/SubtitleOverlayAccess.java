package dev.allotrope.mixin.hud_cache;

import java.util.List;
import net.minecraft.client.gui.components.SubtitleOverlay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(SubtitleOverlay.class)
public interface SubtitleOverlayAccess {
    @Accessor("subtitles") List<?> allotrope$subtitles();
}
