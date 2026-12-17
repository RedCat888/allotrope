package dev.allotrope.render.instances;

/** CPU-only checks for the exact ranges the instance stream and the six indexed quads may fetch. */
final class InstanceLimits {
    static final int STRIDE = 160;
    static final int MAX_BOXES = 4096;
    static final int INDICES = 36;

    private InstanceLimits() {
    }

    static boolean fits(int first, int staged, int emitted, long vertexBytes, int indexWidth, long indexBytes) {
        return first >= 0 && staged == emitted && emitted > 0 && emitted <= MAX_BOXES
                && ((long) first + emitted) * STRIDE <= vertexBytes
                && (indexWidth == 2 || indexWidth == 4) && indexBytes >= INDICES * indexWidth;
    }
}
