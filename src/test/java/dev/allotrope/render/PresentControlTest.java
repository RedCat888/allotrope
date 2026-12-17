package dev.allotrope.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.renderpearl.api.device.GpuSurface;
import java.util.Set;
import org.junit.jupiter.api.Test;

final class PresentControlTest {
    @Test
    void prefersMailboxOverImmediateOverFifo() {
        assertEquals(GpuSurface.PresentMode.MAILBOX,
                PresentControl.chooseNoVsyncMode(
                        Set.of(GpuSurface.PresentMode.IMMEDIATE, GpuSurface.PresentMode.MAILBOX, GpuSurface.PresentMode.FIFO),
                        false));
        assertEquals(GpuSurface.PresentMode.IMMEDIATE,
                PresentControl.chooseNoVsyncMode(
                        Set.of(GpuSurface.PresentMode.IMMEDIATE, GpuSurface.PresentMode.FIFO),
                        false));
        assertEquals(GpuSurface.PresentMode.FIFO,
                PresentControl.chooseNoVsyncMode(Set.of(GpuSurface.PresentMode.FIFO), false));
    }

    @Test
    void resolveDxgiRespectsHardwareSupport() {
        assertFalse(PresentControl.resolveDxgi(true, false));
        assertFalse(PresentControl.resolveDxgi(false, false));
        assertTrue(PresentControl.resolveDxgi(true, true));
        assertFalse(PresentControl.resolveDxgi(false, true));
    }
}
