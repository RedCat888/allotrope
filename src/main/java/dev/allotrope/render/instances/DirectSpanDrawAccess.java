package dev.allotrope.render.instances;

/**
 * Direct off-heap span attachment on {@code StagedVertexBuffer$Draw} so {@link CubeBatch} can skip intermediate
 * {@code ByteBufferBuilder} staging copies and stream directly from per-lane instance buffers into the mapped GPU
 * staging buffer during {@code StagedVertexBuffer.uploadDrawsToBuffers}.
 */
public interface DirectSpanDrawAccess {
    void allotrope$appendDirectSpans(long[] ptrs, int[] boxes, int start, int count, int totalBoxes, int stride);
    boolean allotrope$hasDirectSpans();
    void allotrope$copyDirectSpansTo(long dstAddr);
}
