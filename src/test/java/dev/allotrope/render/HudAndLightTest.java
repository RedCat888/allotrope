package dev.allotrope.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import dev.allotrope.util.LightEpoch;
import org.junit.jupiter.api.Test;

class HudAndLightTest {
    @Test
    void lightEpochAdvancesMonotonicallyAndNeverZero() {
        int a = LightEpoch.current();
        assertNotEquals(0, a);
        LightEpoch.bump();
        int b = LightEpoch.current();
        assertNotEquals(0, b);
        assertEquals(a + 1 == 0 ? 1 : a + 1, b);
    }

    @Test
    void hudCacheInvalidateResetsStateCleanly() {
        HudCache.markRetained();
        HudCache.invalidate();
        assertFalse(HudCache.isReplayFrame());
        assertFalse(HudCache.shouldRetain());
    }
}
