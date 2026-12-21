package dev.allotrope.util;

/** Exposes whether an {@code EntityRenderer} inherits vanilla's default {@code getBoundingBoxForCulling}. */
public interface DefaultCullBoxAccess {
    boolean allotrope$usesDefaultCullBox();
}
