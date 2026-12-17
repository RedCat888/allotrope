package dev.allotrope.mixin.render_fast;

import net.minecraft.client.particle.SingleQuadParticle;
import org.joml.Quaternionf;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Reuses a scratch {@link Quaternionf} in {@link SingleQuadParticle#extract} instead of allocating a new one for
 * every visible particle every frame (~51% of render-thread allocations in normal play).
 */
@Mixin(SingleQuadParticle.class)
public abstract class SingleQuadParticleMixin {
    @Unique
    private static final Quaternionf ALLOTROPE$SCRATCH_QUAT = new Quaternionf();

    @Redirect(
            method = "extract",
            at = @At(value = "NEW", target = "()Lorg/joml/Quaternionf;")
    )
    private Quaternionf allotrope$reuseQuaternion() {
        return ALLOTROPE$SCRATCH_QUAT.identity();
    }
}
