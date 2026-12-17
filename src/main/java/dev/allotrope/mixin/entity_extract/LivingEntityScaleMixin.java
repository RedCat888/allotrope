package dev.allotrope.mixin.entity_extract;

import dev.allotrope.util.CachedScaleAccess;
import net.minecraft.core.Holder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Routes {@link LivingEntity#getScale()} directly through {@link CachedScaleAccess} without Double boxing. */
@Mixin(LivingEntity.class)
public abstract class LivingEntityScaleMixin {
    @Redirect(
            method = "getScale",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/ai/attributes/AttributeMap;getValue(Lnet/minecraft/core/Holder;)D"
            )
    )
    private double allotrope$directCachedScale(AttributeMap map, Holder<Attribute> attribute) {
        return ((CachedScaleAccess) map).allotrope$getScaleValue();
    }
}
