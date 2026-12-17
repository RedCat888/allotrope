package dev.allotrope.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

final class PooledUniformMapTest {
    @Test
    void inlineOperationsAndReentrantForEach() {
        PooledUniformMap map = new PooledUniformMap();
        assertTrue(map.isEmpty());
        assertNull(map.put("DynamicTransforms", "v1"));
        assertNull(map.put("Projection", "v2"));
        assertNull(map.put("Fog", "v3"));

        // Non-interned key equality
        assertEquals("v2", map.get(new String("Projection")));
        assertEquals("v2", map.put(new String("Projection"), "v2b"));
        assertEquals("v2b", map.get("Projection"));
        assertEquals(3, map.size());
        assertTrue(map.containsKey("Fog"));
        assertTrue(map.containsValue("v3"));
        assertEquals("fallback", map.getOrDefault("Missing", "fallback"));

        // Reentrant overwrite inside forEach (FrontendRenderPass.setPipeline pattern)
        Map<String, Object> visited = new HashMap<>();
        map.forEach((k, v) -> {
            visited.put(k, v);
            map.put(k, v);
        });
        assertEquals(Map.of("DynamicTransforms", "v1", "Projection", "v2b", "Fog", "v3"), visited);

        // Remove middle element
        assertEquals("v2b", map.remove("Projection"));
        assertEquals(2, map.size());
        assertFalse(map.containsKey("Projection"));
        assertEquals("v1", map.get("DynamicTransforms"));
        assertEquals("v3", map.get("Fog"));

        // keySet / values / entrySet
        assertEquals(2, map.keySet().size());
        assertEquals(2, map.values().size());
        assertEquals(2, map.entrySet().size());

        // Clear & reuse
        map.clear();
        assertTrue(map.isEmpty());
        assertNull(map.get("DynamicTransforms"));
    }

    @Test
    void spillsCleanlyPastInlineCapacityAndRecoversOnClear() {
        PooledUniformMap map = new PooledUniformMap();
        for (int i = 0; i < 40; i++) {
            assertNull(map.put("u" + i, i));
        }
        assertEquals(40, map.size());
        for (int i = 0; i < 40; i++) {
            assertEquals(i, map.get("u" + i));
        }
        assertEquals(15, map.remove("u15"));
        assertEquals(39, map.size());

        map.clear();
        assertTrue(map.isEmpty());
        assertNull(map.put("afterClear", 99));
        assertEquals(99, map.get("afterClear"));
        assertEquals(1, map.size());
    }
}
