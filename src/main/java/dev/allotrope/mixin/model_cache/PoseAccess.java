package dev.allotrope.mixin.model_cache;

import com.mojang.blaze3d.vertex.PoseStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(PoseStack.Pose.class)
public interface PoseAccess {
    @Accessor("trustedNormals") boolean allotrope$trustedNormals();
}
