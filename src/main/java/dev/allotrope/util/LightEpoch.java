package dev.allotrope.util;

/** Monotonic epoch incremented on client light updates to invalidate per-entity light caches immediately. */
public final class LightEpoch {
    private static int epoch = 1;

    private LightEpoch() {
    }

    public static int current() {
        return epoch;
    }

    public static void bump() {
        int next = epoch + 1;
        epoch = next == 0 ? 1 : next;
    }
}
