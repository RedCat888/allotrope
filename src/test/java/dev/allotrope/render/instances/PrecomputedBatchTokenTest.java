package dev.allotrope.render.instances;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class PrecomputedBatchTokenTest {
    @Test
    void coalescesAdjacentSpansAndPreservesNonAdjacent() {
        PrecomputedBatchToken tok = new PrecomputedBatchToken();
        tok.init(null, null);

        long base = 0x10000L;
        tok.addSpan(base, 4);
        tok.addSpan(base + 4L * InstanceLimits.STRIDE, 6); // immediately adjacent
        assertEquals(1, tok.spanCount);
        assertEquals(10, tok.totalBoxes);
        assertEquals(base, tok.ptrs[0]);
        assertEquals(10, tok.boxes[0]);

        long next = 0x50000L;
        tok.addSpan(next, 3); // non-adjacent
        assertEquals(2, tok.spanCount);
        assertEquals(13, tok.totalBoxes);
        assertEquals(next, tok.ptrs[1]);
        assertEquals(3, tok.boxes[1]);

        tok.addSpan(next + 3L * InstanceLimits.STRIDE, 2); // adjacent to second
        assertEquals(2, tok.spanCount);
        assertEquals(15, tok.totalBoxes);
        assertEquals(5, tok.boxes[1]);

        tok.addSpan(0x90000L, 0); // zero boxes ignored
        assertEquals(2, tok.spanCount);
        assertEquals(15, tok.totalBoxes);

        tok.clear();
        assertEquals(0, tok.spanCount);
        assertEquals(0, tok.totalBoxes);
    }

    @Test
    void growsSpanArraysCleanly() {
        PrecomputedBatchToken tok = new PrecomputedBatchToken();
        tok.init(null, null);
        for (int i = 0; i < 80; i++) {
            tok.addSpan(0x100000L + i * 0x10000L, 2);
        }
        assertEquals(80, tok.spanCount);
        assertEquals(160, tok.totalBoxes);
        assertEquals(0x100000L + 79 * 0x10000L, tok.ptrs[79]);
        assertEquals(2, tok.boxes[79]);
    }
}
