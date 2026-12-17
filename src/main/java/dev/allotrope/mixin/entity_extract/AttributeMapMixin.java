package dev.allotrope.mixin.entity_extract;

import dev.allotrope.util.CachedScaleAccess;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Holder;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeMap;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Caches {@link Attributes#SCALE} on {@link AttributeMap}, invalidated on any attribute mutation.
 * Exposes a direct primitive fast path ({@link CachedScaleAccess}) to avoid boxed {@code CallbackInfoReturnable}
 * overhead on {@code LivingEntity.getScale()}.
 */
@Mixin(AttributeMap.class)
public abstract class AttributeMapMixin implements CachedScaleAccess {
    @Shadow @Final private Map<Holder<Attribute>, AttributeInstance> attributes;
    @Shadow @Final private AttributeSupplier supplier;

    @Unique private double allotrope$cachedScale = Double.NaN;

    @Override
    public double allotrope$getScaleValue() {
        double v = this.allotrope$cachedScale;
        if (!Double.isNaN(v)) {
            return v;
        }
        AttributeInstance own = this.attributes.get(Attributes.SCALE);
        v = own != null ? own.getValue() : this.supplier.getValue(Attributes.SCALE);
        this.allotrope$cachedScale = v;
        return v;
    }

    @Inject(method = "getValue", at = @At("HEAD"), cancellable = true)
    private void allotrope$fastGetScale(Holder<Attribute> attribute, CallbackInfoReturnable<Double> cir) {
        if (attribute == Attributes.SCALE) {
            cir.setReturnValue(this.allotrope$getScaleValue());
        }
    }

    @Inject(method = "onAttributeModified", at = @At("HEAD"))
    private void allotrope$onModified(AttributeInstance instance, CallbackInfo ci) {
        if (instance.getAttribute() == Attributes.SCALE) {
            this.allotrope$cachedScale = Double.NaN;
        }
    }

    @Inject(method = "getInstance", at = @At("HEAD"))
    private void allotrope$onGetInstance(Holder<Attribute> attribute, CallbackInfoReturnable<AttributeInstance> cir) {
        if (attribute == Attributes.SCALE) {
            this.allotrope$cachedScale = Double.NaN;
        }
    }

    @Inject(method = {"assignAllValues", "assignBaseValues", "assignPermanentModifiers"}, at = @At("HEAD"))
    private void allotrope$onAssign(AttributeMap other, CallbackInfo ci) {
        this.allotrope$cachedScale = Double.NaN;
    }

    @Inject(method = "resetBaseValue", at = @At("HEAD"))
    private void allotrope$onReset(Holder<Attribute> attribute, CallbackInfoReturnable<Boolean> cir) {
        if (attribute == Attributes.SCALE) {
            this.allotrope$cachedScale = Double.NaN;
        }
    }

    @Inject(method = "apply", at = @At("HEAD"))
    private void allotrope$onApply(List<AttributeInstance.Packed> packedAttributes, CallbackInfo ci) {
        this.allotrope$cachedScale = Double.NaN;
    }
}
