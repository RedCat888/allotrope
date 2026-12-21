package dev.allotrope.util;

/** Direct O(1) cached main {@code EntityRenderer} slot on {@code EntityType} (eliminates map lookup per entity). */
public interface EntityTypeRendererAccess {
    Object allotrope$mainRenderer();
    void allotrope$setMainRenderer(Object renderer);
}
