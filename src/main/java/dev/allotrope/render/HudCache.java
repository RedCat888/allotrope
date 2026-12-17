package dev.allotrope.render;

import dev.allotrope.mixin.hud_cache.BossHealthOverlayAccess;
import dev.allotrope.mixin.hud_cache.ChatComponentAccess;
import dev.allotrope.mixin.hud_cache.HudAccess;
import dev.allotrope.mixin.hud_cache.PlayerTabOverlayAccess;
import dev.allotrope.mixin.hud_cache.SubtitleOverlayAccess;
import dev.allotrope.mixin.hud_cache.ToastInstanceAccess;
import dev.allotrope.mixin.hud_cache.ToastManagerAccess;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.Hud;
import net.minecraft.client.gui.components.DebugScreenOverlay;
import net.minecraft.client.gui.components.toasts.Toast;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.EntityHitResult;

/**
 * Intra-tick 2D HUD extract & mesh cache.
 *
 * <p>When no screen/overlay is open and the HUD has no continuous partial-tick animations active, Minecraft's
 * 2D HUD state is identical across all frames within the same 20 Hz client tick. Retaining {@code GuiRenderer}'s
 * uploaded {@code StagedVertexBuffer} and draw list skips both {@code Gui.extractRenderState} (~8% of normal-play
 * render thread) and {@code GuiRenderer.prepare + upload} (~4.5%), while replaying {@code GuiRenderer.draw()}
 * directly onto the framebuffer so crosshair inversion and transparency stay bit-exact.
 */
public final class HudCache {
    public static boolean enabled = true;
    private static final boolean STATS = Boolean.getBoolean("allotrope.hud_cache.stats");
    private static long statHits, statRecords, statBypasses;
    private static String lastBypassReason = "none";

    private static final int BYPASS = 0;
    private static final int RECORD = 1;
    private static final int REPLAY = 2;

    private static int frameMode = BYPASS;
    private static boolean hasRetained;
    private static long lastHash;
    private static int lastTick = Integer.MIN_VALUE;
    private static int lastWinW, lastWinH, lastGuiScale;
    private static int lastSlot = -1;
    private static int lastGameMode = -1;
    private static int lastCamera = -1;

    private HudCache() {
    }

    public static void invalidate() {
        hasRetained = false;
        frameMode = BYPASS;
        lastTick = Integer.MIN_VALUE;
    }

    public static boolean isReplayFrame() {
        return frameMode == REPLAY;
    }

    public static boolean shouldRetain() {
        return frameMode == RECORD;
    }

    public static void markRetained() {
        hasRetained = true;
    }

    public static void clearRetainedFlag() {
        hasRetained = false;
    }

    /**
     * Evaluates HUD cache eligibility at the start of {@link Gui#extractRenderState}.
     * Returns {@code true} if extraction can be skipped completely (cached GPU draws will be replayed).
     */
    public static boolean beginExtract(Minecraft mc, Gui gui, boolean renderHud) {
        if (!enabled || !renderHud || gui.screen() != null || gui.overlay() != null
                || mc.level == null || mc.player == null || mc.gameMode == null) {
            return bypass("screen_or_null");
        }
        Hud hud = gui.hud;
        if (hud.isHidden()) {
            return bypass("hidden");
        }
        HudAccess ha = (HudAccess) hud;
        DebugScreenOverlay dbg = ha.allotrope$debugOverlay();
        if (dbg.showDebugScreen() || dbg.showProfilerChart() || dbg.showFpsCharts() || dbg.showNetworkCharts()) {
            return bypass("debug");
        }
        if (((PlayerTabOverlayAccess) ha.allotrope$tabList()).allotrope$visible()) return bypass("tab");
        if (ha.allotrope$chat().isChatFocused()) return bypass("chat");
        if (!((SubtitleOverlayAccess) ha.allotrope$subtitleOverlay()).allotrope$subtitles().isEmpty()) return bypass("subtitles");
        if (!((BossHealthOverlayAccess) ha.allotrope$bossOverlay()).allotrope$events().isEmpty()) return bypass("boss");
        ToastManagerAccess tm = (ToastManagerAccess) gui.toastManager();
        if (!tm.allotrope$queued().isEmpty() || tm.allotrope$nowPlayingToast() != null) {
            return bypass("toasts_queue");
        }
        List<?> visibleToasts = tm.allotrope$visibleToasts();
        long toastHash = visibleToasts.size();
        for (int i = 0, n = visibleToasts.size(); i < n; i++) {
            ToastInstanceAccess ti = (ToastInstanceAccess) visibleToasts.get(i);
            if (ti.allotrope$visiblePortion() != 1.0F || ti.allotrope$visibility() != Toast.Visibility.SHOW) {
                return bypass("toast_anim");
            }
            toastHash = mix(toastHash, System.identityHashCode(ti.allotrope$toast()));
            toastHash = mix(toastHash, ti.allotrope$firstSlotIndex());
        }
        if (ha.allotrope$overlayMessageTime() > 0 || ha.allotrope$titleTime() > 0 || ha.allotrope$toolHighlightTimer() > 0) {
            return bypass("text_timer");
        }
        if (ha.allotrope$autosaveIndicatorValue() > 0.005F || ha.allotrope$lastAutosaveIndicatorValue() > 0.005F) {
            return bypass("autosave");
        }
        if (ha.allotrope$scopeScale() != 0.5F) {
            return bypass("scope:" + ha.allotrope$scopeScale());
        }

        LocalPlayer p = mc.player;
        if (p.isSleeping() || p.isSpectator() || p.getTicksFrozen() > 0
                || p.portalEffectIntensity != 0.0F || p.oPortalEffectIntensity != 0.0F
                || p.getAttackStrengthScale(0.5F) < 1.0F
                || mc.hitResult instanceof EntityHitResult) {
            return bypass("player");
        }

        Inventory inv = p.getInventory();
        long h = 0x9E3779B97F4A7C15L ^ toastHash;
        for (int i = 0; i < 9; i++) {
            ItemStack st = inv.getItem(i);
            if (st.getPopTime() > 0) {
                return bypass("pop");
            }
            h = mix(h, System.identityHashCode(st.getItem()));
            h = mix(h, st.getCount());
            h = mix(h, st.getDamageValue());
            h = mix(h, st.isBarVisible() ? st.getBarWidth() : -1);
            h = mix(h, st.hasFoil() ? 1 : 0);
        }
        ItemStack off = p.getOffhandItem();
        if (off.getPopTime() > 0) {
            return bypass("offpop");
        }
        h = mix(h, System.identityHashCode(off.getItem()));
        h = mix(h, off.getCount());
        h = mix(h, off.getDamageValue());

        h = mix(h, Float.floatToRawIntBits(p.getHealth()));
        h = mix(h, Float.floatToRawIntBits(p.getAbsorptionAmount()));
        h = mix(h, p.getArmorValue());
        h = mix(h, p.getAirSupply());
        h = mix(h, p.experienceLevel);
        h = mix(h, Float.floatToRawIntBits(p.experienceProgress));
        h = mix(h, p.getFoodData().getFoodLevel());
        h = mix(h, System.identityHashCode(p.getVehicle()));
        h = mix(h, ((ChatComponentAccess) ha.allotrope$chat()).allotrope$trimmedMessages().size());

        int tick = ha.allotrope$tickCount();
        var win = mc.getWindow();
        int winW = win.getWidth();
        int winH = win.getHeight();
        int guiScale = win.getGuiScale();
        int slot = inv.getSelectedSlot();
        int mode = mc.gameMode.getPlayerMode().ordinal();
        int cam = mc.options.getCameraType().ordinal();

        if (hasRetained
                && tick == lastTick
                && h == lastHash
                && winW == lastWinW && winH == lastWinH && guiScale == lastGuiScale
                && slot == lastSlot && mode == lastGameMode && cam == lastCamera) {
            frameMode = REPLAY;
            if (STATS) {
                statHits++;
                maybeLogStats();
            }
            return true;
        }

        lastTick = tick;
        lastHash = h;
        lastWinW = winW;
        lastWinH = winH;
        lastGuiScale = guiScale;
        lastSlot = slot;
        lastGameMode = mode;
        lastCamera = cam;
        frameMode = RECORD;
        if (STATS) {
            statRecords++;
            maybeLogStats();
        }
        return false;
    }

    private static boolean bypass(String reason) {
        frameMode = BYPASS;
        if (STATS) {
            statBypasses++;
            lastBypassReason = reason;
            maybeLogStats();
        }
        return false;
    }

    private static void maybeLogStats() {
        long total = statHits + statRecords + statBypasses;
        if ((total & 1023) == 0) {
            dev.allotrope.Allotrope.LOG.info("[hud_cache] hits={} ({}%) records={} bypasses={} lastBypass={}",
                    statHits, total == 0 ? 0 : (statHits * 100 / total), statRecords, statBypasses, lastBypassReason);
        }
    }

    private static long mix(long h, int v) {
        return (h ^ v) * 0x100000001B3L;
    }
}
