package dev.allotrope.util;

/** Per-{@code EntityType} primitive metadata for {@code ParallelEntityPipeline} (eliminates hash lookups per entity). */
public interface EntityTypeDeferredAccess {
    /** {@code -1} if ineligible/blacklisted for deferred submit; {@code 0..3} for max layer render order. */
    byte allotrope$deferredMaxOrder();
    void allotrope$setDeferredMaxOrder(byte maxOrder);

    /** Dense slot index into per-lane audited renderer array, or {@code -1} if not an audited vanilla renderer. */
    int allotrope$rendererSlot();
    void allotrope$setRendererSlot(int slot);
}
