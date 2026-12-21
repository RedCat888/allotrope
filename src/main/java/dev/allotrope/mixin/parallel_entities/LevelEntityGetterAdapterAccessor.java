package dev.allotrope.mixin.parallel_entities;

import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.EntityLookup;
import net.minecraft.world.level.entity.LevelEntityGetterAdapter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(LevelEntityGetterAdapter.class)
public interface LevelEntityGetterAdapterAccessor<T extends EntityAccess> {
    @Accessor("visibleEntities")
    EntityLookup<T> allotrope$visibleEntities();
}
