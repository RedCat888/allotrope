package dev.allotrope.mixin.render_fast;

import dev.allotrope.util.LightEpoch;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Caches base {@link Particle#getLightCoords(float)} per client tick, {@link LightEpoch}, and block cell.
 * Subclasses that override {@code getLightCoords} (e.g. emissive flame particles) still apply their own logic.
 */
@Mixin(Particle.class)
public abstract class ParticleLightCacheMixin {
    @Shadow @Final protected ClientLevel level;
    @Shadow protected double x;
    @Shadow protected double y;
    @Shadow protected double z;

    @Unique private long allotrope$pLightTick = Long.MIN_VALUE;
    @Unique private int allotrope$pLightEpoch;
    @Unique private long allotrope$pLightPos;
    @Unique private int allotrope$pLightVal;

    @Inject(method = "getLightCoords", at = @At("HEAD"), cancellable = true)
    private void allotrope$tryParticleLight(float partialTick, CallbackInfoReturnable<Integer> cir) {
        ClientLevel lvl = this.level;
        if (lvl == null) return;
        long tick = lvl.getGameTime();
        int epoch = LightEpoch.current();
        long pos = BlockPos.asLong(Mth.floor(this.x), Mth.floor(this.y), Mth.floor(this.z));
        if (this.allotrope$pLightTick == tick
                && this.allotrope$pLightEpoch == epoch
                && this.allotrope$pLightPos == pos) {
            cir.setReturnValue(this.allotrope$pLightVal);
        }
    }

    @Inject(method = "getLightCoords", at = @At("RETURN"))
    private void allotrope$storeParticleLight(float partialTick, CallbackInfoReturnable<Integer> cir) {
        ClientLevel lvl = this.level;
        if (lvl == null) return;
        this.allotrope$pLightTick = lvl.getGameTime();
        this.allotrope$pLightEpoch = LightEpoch.current();
        this.allotrope$pLightPos = BlockPos.asLong(Mth.floor(this.x), Mth.floor(this.y), Mth.floor(this.z));
        this.allotrope$pLightVal = cir.getReturnValueI();
    }
}
