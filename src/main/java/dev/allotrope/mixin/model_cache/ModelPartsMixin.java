package dev.allotrope.mixin.model_cache;

import dev.allotrope.render.ModelCache;
import java.util.List;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.ModelPart;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

/** Array snapshot of {@code Model.allParts} (immutable list) for allocation-free iteration. */
@Mixin(Model.class)
public abstract class ModelPartsMixin implements ModelCache.PartsHolder {
    @Shadow @Final private List<ModelPart> allParts;
    @Unique private ModelPart[] allotrope$parts;

    @Override
    public final ModelPart[] allotrope$parts() {
        ModelPart[] p = this.allotrope$parts;
        if (p == null) {
            p = this.allotrope$parts = this.allParts.toArray(new ModelPart[0]);
        }
        return p;
    }

    /**
     * @author allotrope
     * @reason iterate the array snapshot; the immutable-list iterator was 3.7% of the render thread (allocated per call)
     */
    @Overwrite
    public final void resetPose() {
        ModelPart[] parts = this.allotrope$parts;
        if (parts == null) {
            parts = this.allotrope$parts = this.allParts.toArray(new ModelPart[0]);
        }
        for (int i = 0, n = parts.length; i < n; i++) {
            parts[i].resetPose();
        }
    }
}
