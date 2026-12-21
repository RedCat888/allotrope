package dev.allotrope.mixin.render_fast;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Direct array accessors for {@code QuadParticleRenderState$Storage} to enable single-reserve bulk emission. */
@Mixin(targets = "net.minecraft.client.renderer.state.level.QuadParticleRenderState$Storage")
public interface QuadParticleStorageAccessor {
    @Accessor("floatValues")
    float[] allotrope$floatValues();

    @Accessor("intValues")
    int[] allotrope$intValues();

    @Accessor("currentParticleIndex")
    int allotrope$count();
}
