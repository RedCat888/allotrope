package dev.allotrope.mixin.alloc_tick;

import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Avoids allocating a fresh {@code PathType[]} array clone via {@code PathType.values()} on every
 * {@link WalkNodeEvaluator#getPathTypeFromState} call (gated off when Lithium is loaded).
 */
@Mixin(WalkNodeEvaluator.class)
public abstract class WalkNodeEvaluatorMixin {
    @Unique
    private static final PathType[] ALLOTROPE_PATH_TYPES = PathType.values();

    @Redirect(
            method = "getPathTypeFromState",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/pathfinder/PathType;values()[Lnet/minecraft/world/level/pathfinder/PathType;")
    )
    private static PathType[] allotrope$cachedPathTypes() {
        return ALLOTROPE_PATH_TYPES;
    }
}
