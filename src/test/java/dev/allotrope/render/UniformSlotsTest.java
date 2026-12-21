package dev.allotrope.render;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class UniformSlotsTest {
    @Test
    void hotLiteralsAndDynamicSlotsMapTo64BitMask() {
        int dt = UniformSlots.slotOf("DynamicTransforms");
        int proj = UniformSlots.slotOf("Projection");
        int s0 = UniformSlots.slotOf("Sampler0");
        int ug = UniformSlots.slotOf("u_Globals");
        assertTrue(dt >= 0 && dt < UniformSlots.MAX_SLOTS);
        assertTrue(proj >= 0 && proj < UniformSlots.MAX_SLOTS);
        assertTrue(s0 >= 0 && s0 < UniformSlots.MAX_SLOTS);
        assertTrue(ug >= 0 && ug < UniformSlots.MAX_SLOTS);
        assertNotEquals(dt, proj);
        assertNotEquals(proj, s0);

        // Non-interned equal string still resolves to the exact same slot
        assertEquals(dt, UniformSlots.slotOf(new String("DynamicTransforms")));
        assertEquals(ug, UniformSlots.slotOf(new String("u_Globals")));

        // Verify slots past bit 31 work cleanly with 64-bit long bitmasks
        int lastSlot = -1;
        for (int i = 0; i < 36; i++) {
            lastSlot = UniformSlots.register("CustomUniform_" + i);
            assertTrue(lastSlot >= 0 && lastSlot < 64);
        }
        assertTrue(lastSlot >= 32, "Expected dynamic registration beyond bit 31");
        assertEquals(lastSlot, UniformSlots.slotOf(new String("CustomUniform_35")));

        PooledUniformMap map = new PooledUniformMap();
        Object a = new Object();
        Object b = new Object();
        Object hi = new Object();
        map.putSlot(dt, a);
        map.putSlot(s0, b);
        map.putSlot(lastSlot, hi);

        assertEquals((1L << dt) | (1L << s0) | (1L << lastSlot), map.slotMask);
        assertSame(a, map.get("DynamicTransforms"));
        assertSame(b, map.get("Sampler0"));
        assertSame(hi, map.get("CustomUniform_35"));
        assertTrue(map.containsKey("DynamicTransforms"));
        assertTrue(map.containsKey("CustomUniform_35"));
        assertFalse(map.containsKey("Projection"));

        map.putSlot(dt, null);
        assertEquals((1L << s0) | (1L << lastSlot), map.slotMask);
        assertNull(map.get("DynamicTransforms"));

        map.clear();
        assertEquals(0L, map.slotMask);
        assertNull(map.get("Sampler0"));
        assertNull(map.get("CustomUniform_35"));
    }
}
