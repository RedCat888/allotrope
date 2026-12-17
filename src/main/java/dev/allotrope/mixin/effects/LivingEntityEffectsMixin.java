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

/**
 * Server-side {@code tickEffects} allocates a key-set iterator every tick for every living entity, even with no
 * active effects (the common case). With none there is nothing to tick or remove, so skip the method entirely.
 * The client branch (effect particles) is untouched.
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
}
