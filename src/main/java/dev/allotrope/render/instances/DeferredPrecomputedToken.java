package dev.allotrope.render.instances;

/**
 * Zero-allocation per-order marker submitted into {@code ModelFeatureRenderer}'s {@code order(0..3)} groups so
 * asynchronous Stage 2 entity cuboid emission overlaps with block-entity, particle, HUD, item, and shadow processing,
 * joining once when the first {@code ModelFeatureRenderer} order group prepares its draws.
 */
public final class DeferredPrecomputedToken {
    public static final int MAX_ORDERS = 4;

    private static final DeferredPrecomputedToken[] BY_ORDER = {
            new DeferredPrecomputedToken(0),
            new DeferredPrecomputedToken(1),
            new DeferredPrecomputedToken(2),
            new DeferredPrecomputedToken(3)
    };

    public final int order;

    private DeferredPrecomputedToken(int order) {
        this.order = order;
    }

    public static DeferredPrecomputedToken forOrder(int order) {
        return BY_ORDER[order];
    }
}
