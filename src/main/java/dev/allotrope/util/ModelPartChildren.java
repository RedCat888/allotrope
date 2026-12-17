package dev.allotrope.util;

import net.minecraft.client.model.geom.ModelPart;

/** Implemented by ModelPart via mixin: a cached array view of the children map, in map iteration order. */
public interface ModelPartChildren {
    ModelPart[] allotrope$children();
}
