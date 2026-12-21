package dev.allotrope.util;

import java.util.function.Supplier;
import net.minecraft.client.resources.model.cuboid.ItemTransform;
import org.joml.Vector3fc;

/** Accessors for {@code ItemStackRenderState$LayerRenderState} bounding-box cache keys. */
public interface LayerRenderStateAccess {
    Supplier<Vector3fc[]> allotrope$extents();
    ItemTransform allotrope$itemTransform();
    boolean allotrope$hasLocalTransform();
}
