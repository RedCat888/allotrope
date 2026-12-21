package dev.allotrope.mixin.entity_extract;

import dev.allotrope.util.EntityTypeRendererAccess;
import net.minecraft.world.entity.EntityType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(EntityType.class)
public abstract class EntityTypeRendererMixin implements EntityTypeRendererAccess {
    @Unique private Object allotrope$mainRenderer;

    @Override
    public Object allotrope$mainRenderer() {
        return this.allotrope$mainRenderer;
    }

    @Override
    public void allotrope$setMainRenderer(Object renderer) {
        this.allotrope$mainRenderer = renderer;
    }
}
