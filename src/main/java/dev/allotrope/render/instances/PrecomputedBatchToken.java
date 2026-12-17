package dev.allotrope.render.instances;

import java.util.Arrays;
import net.minecraft.client.renderer.rendertype.RenderType;

/**
 * Coalesced batch of pre-emitted 112-byte cuboid instance spans sharing one {@link RenderType} and
 * {@link CubePipeline}. Pooled across frames on the render thread so {@code SubmitNodeStorage} and
 * {@code ModelFeatureRenderer} process ~6 batches per frame instead of ~1,000 individual entity submits.
 */
public final class PrecomputedBatchToken {
    public RenderType renderType;
    public CubePipeline pipeline;
    public long[] ptrs = new long[32];
    public int[] boxes = new int[32];
    public int spanCount;
    public int totalBoxes;

    public void init(RenderType renderType, CubePipeline pipeline) {
        this.renderType = renderType;
        this.pipeline = pipeline;
        this.spanCount = 0;
        this.totalBoxes = 0;
    }

    public void addSpan(long ptr, int count) {
        if (count <= 0) return;
        int n = this.spanCount;
        // Coalesce immediately-adjacent memory spans into a single memCopy
        if (n > 0) {
            int prev = n - 1;
            if (this.ptrs[prev] + (long) this.boxes[prev] * InstanceLimits.STRIDE == ptr) {
                this.boxes[prev] += count;
                this.totalBoxes += count;
                return;
            }
        }
        if (n == this.ptrs.length) {
            int nextCap = n << 1;
            this.ptrs = Arrays.copyOf(this.ptrs, nextCap);
            this.boxes = Arrays.copyOf(this.boxes, nextCap);
        }
        this.ptrs[n] = ptr;
        this.boxes[n] = count;
        this.spanCount = n + 1;
        this.totalBoxes += count;
    }

    public void clear() {
        this.renderType = null;
        this.pipeline = null;
        this.spanCount = 0;
        this.totalBoxes = 0;
    }
}
