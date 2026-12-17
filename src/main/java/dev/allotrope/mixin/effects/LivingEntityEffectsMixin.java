package dev.allotrope.mixin.effects;

import java.util.Map;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Fast-paths {@code tickEffects}, {@code hasEffect}, and {@code getEffect} when {@code activeEffects} is empty
 * (the common case for mobs). Avoids key-set iterator allocations on server ticks and {@code HashMap.hash}/lookup
 * during client-side glowing checks ({@code LivingEntity.isCurrentlyGlowing}).
 */
@Mixin(LivingEntity.class)
public abstract class LivingEntityEffectsMixin {
    @Shadow @Final private Map<Holder<MobEffect>, MobEffectInstance> activeEffects;

    @Inject(method = "tickEffects", at = @At("HEAD"), cancellable = true)
    private void allotrope$skipEmpty(CallbackInfo ci) {
        if (this.activeEffects.isEmpty() && ((LivingEntity) (Object) this).level() instanceof ServerLevel) {
            ci.cancel();
        }
    }

    @Inject(method = "hasEffect", at = @At("HEAD"), cancellable = true)
    private void allotrope$fastHasEffect(Holder<MobEffect> effect, CallbackInfoReturnable<Boolean> cir) {
        if (this.activeEffects.isEmpty()) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "getEffect", at = @At("HEAD"), cancellable = true)
    private void allotrope$fastGetEffect(Holder<MobEffect> effect, CallbackInfoReturnable<MobEffectInstance> cir) {
        if (this.activeEffects.isEmpty()) {
            cir.setReturnValue(null);
        }
    }
}
