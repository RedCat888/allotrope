package dev.allotrope.mixin.cube_instances;

import dev.allotrope.render.instances.CubeModel;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.ModelPart;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

@Mixin(Model.class)
public abstract class ModelMixin implements CubeModel.Holder {
    @Shadow public abstract ModelPart root();
    @Unique private CubeModel allotrope$boxes;

    @Override
    public CubeModel allotrope$boxes() {
        if (allotrope$boxes == null) {
            allotrope$boxes = getClass().getName().startsWith("net.minecraft.") ? CubeModel.bake(root()) : CubeModel.UNSUPPORTED;
        }
        return allotrope$boxes;
    }
}
