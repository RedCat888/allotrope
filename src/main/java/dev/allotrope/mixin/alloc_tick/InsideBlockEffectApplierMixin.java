package dev.allotrope.mixin.alloc_tick;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.InsideBlockEffectApplier;
import net.minecraft.world.entity.InsideBlockEffectType;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Avoids {@code flushStep()} EnumMap lookups, empty {@code ArrayList.addAll()} array copies, and empty
 * {@code finalEffects} iterator allocations on every entity tick when no inside-block effects were recorded.
 */
@Mixin(InsideBlockEffectApplier.StepBasedCollector.class)
public abstract class InsideBlockEffectApplierMixin {
    @Shadow
    @Final
    private static InsideBlockEffectType[] APPLY_ORDER;

    @Shadow
    @Final
    private Set<InsideBlockEffectType> effectsInStep;

    @Shadow
    @Final
    private Map<InsideBlockEffectType, List<Consumer<Entity>>> beforeEffectsInStep;

    @Shadow
    @Final
    private Map<InsideBlockEffectType, List<Consumer<Entity>>> afterEffectsInStep;

    @Shadow
    @Final
    private List<Consumer<Entity>> finalEffects;

    @Shadow
    private int lastStep;

    @Unique
    private boolean allotrope$hasPending;

    @Inject(method = "apply", at = @At("HEAD"))
    private void allotrope$markApply(InsideBlockEffectType type, CallbackInfo ci) {
        this.allotrope$hasPending = true;
    }

    @Inject(method = "runBefore", at = @At("HEAD"))
    private void allotrope$markBefore(InsideBlockEffectType type, Consumer<Entity> effect, CallbackInfo ci) {
        this.allotrope$hasPending = true;
    }

    @Inject(method = "runAfter", at = @At("HEAD"))
    private void allotrope$markAfter(InsideBlockEffectType type, Consumer<Entity> effect, CallbackInfo ci) {
        this.allotrope$hasPending = true;
    }

    @Inject(method = "flushStep", at = @At("HEAD"), cancellable = true)
    private void allotrope$fastFlushStep(CallbackInfo ci) {
        if (!this.allotrope$hasPending) {
            ci.cancel();
            return;
        }
        this.allotrope$hasPending = false;
        for (InsideBlockEffectType type : APPLY_ORDER) {
            List<Consumer<Entity>> before = this.beforeEffectsInStep.get(type);
            if (!before.isEmpty()) {
                for (int i = 0, n = before.size(); i < n; i++) {
                    this.finalEffects.add(before.get(i));
                }
                before.clear();
            }
            if (this.effectsInStep.remove(type)) {
                this.finalEffects.add(type.effect());
            }
            List<Consumer<Entity>> after = this.afterEffectsInStep.get(type);
            if (!after.isEmpty()) {
                for (int i = 0, n = after.size(); i < n; i++) {
                    this.finalEffects.add(after.get(i));
                }
                after.clear();
            }
        }
        ci.cancel();
    }

    @Inject(method = "applyAndClear", at = @At("HEAD"), cancellable = true)
    private void allotrope$fastApplyAndClear(Entity entity, CallbackInfo ci) {
        if (!this.allotrope$hasPending && this.finalEffects.isEmpty()) {
            this.lastStep = -1;
            ci.cancel();
        }
    }
}
