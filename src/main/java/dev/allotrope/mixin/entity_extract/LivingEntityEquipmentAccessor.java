package dev.allotrope.mixin.entity_extract;

import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(LivingEntity.class)
public interface LivingEntityEquipmentAccessor {
    @Accessor("equipment")
    EntityEquipment allotrope$equipment();
}
