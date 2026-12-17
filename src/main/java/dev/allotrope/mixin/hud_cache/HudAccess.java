package dev.allotrope.mixin.hud_cache;

import net.minecraft.client.gui.Hud;
import net.minecraft.client.gui.components.BossHealthOverlay;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.gui.components.DebugScreenOverlay;
import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.client.gui.components.SubtitleOverlay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(Hud.class)
public interface HudAccess {
    @Accessor("tickCount") int allotrope$tickCount();
    @Accessor("overlayMessageTime") int allotrope$overlayMessageTime();
    @Accessor("titleTime") int allotrope$titleTime();
    @Accessor("toolHighlightTimer") int allotrope$toolHighlightTimer();
    @Accessor("autosaveIndicatorValue") float allotrope$autosaveIndicatorValue();
    @Accessor("lastAutosaveIndicatorValue") float allotrope$lastAutosaveIndicatorValue();
    @Accessor("scopeScale") float allotrope$scopeScale();
    @Accessor("debugOverlay") DebugScreenOverlay allotrope$debugOverlay();
    @Accessor("subtitleOverlay") SubtitleOverlay allotrope$subtitleOverlay();
    @Accessor("tabList") PlayerTabOverlay allotrope$tabList();
    @Accessor("bossOverlay") BossHealthOverlay allotrope$bossOverlay();
    @Accessor("chat") ChatComponent allotrope$chat();
}
