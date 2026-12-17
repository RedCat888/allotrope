package dev.allotrope.render.instances;

/**
 * Zero-allocation marker submitted once per frame into {@code ModelFeatureRenderer}'s {@code order(0)} group so
 * asynchronous Stage 2 entity cuboid emission overlaps with block-entity, particle, HUD, item, and shadow processing,
 * joining only when {@code ModelFeatureRenderer} actually needs the precomputed instance buffers.
 */
public final class DeferredPrecomputedToken {
    public static final DeferredPrecomputedToken INSTANCE = new DeferredPrecomputedToken();

    private DeferredPrecomputedToken() {
    }
}
