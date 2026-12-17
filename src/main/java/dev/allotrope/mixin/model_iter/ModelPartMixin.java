package dev.allotrope.mixin.model_iter;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.allotrope.render.ModelCache;
import dev.allotrope.util.ModelPartChildren;
import java.util.List;
import java.util.Map;
import net.minecraft.client.model.geom.ModelPart;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Vanilla walks {@code children.values()} with a fresh iterator for every part of every model of every entity each
 * frame. The recursion defeats escape analysis, so in an entity-heavy scene this was ~53% of all render-thread
 * allocation (profiled: 600 MB/s at ~950 entities). We iterate a cached array built in the map's own iteration order;
 * the array is rebuilt if the map's size ever changes. Same parts, same order, same calls.
 */
@Mixin(ModelPart.class)
public abstract class ModelPartMixin implements ModelPartChildren {
    @Shadow public boolean visible;
    @Shadow public boolean skipDraw;
    @Shadow @Final private List<ModelPart.Cube> cubes;
    @Shadow @Final private Map<String, ModelPart> children;

    @Unique private ModelPart[] allotrope$childArray;

    @Shadow public abstract void translateAndRotate(PoseStack poseStack);

    @Shadow protected abstract void compile(PoseStack.Pose pose, VertexConsumer builder, int lightCoords, int overlayCoords, int color);

    @Override
    public ModelPart[] allotrope$children() {
        ModelPart[] arr = this.allotrope$childArray;
        if (arr == null || arr.length != this.children.size()) {
            arr = this.children.values().toArray(new ModelPart[0]);
            this.allotrope$childArray = arr;
        }
        return arr;
    }

    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;III)V",
            at = @At("HEAD"), cancellable = true)
    private void allotrope$render(PoseStack poseStack, VertexConsumer buffer, int lightCoords, int overlayCoords, int color, CallbackInfo ci) {
        ci.cancel();
        if (!this.visible) {
            return;
        }
        ModelPart[] kids = this.allotrope$children();
        if (this.cubes.isEmpty() && kids.length == 0) {
            return;
        }
        poseStack.pushPose();
        this.translateAndRotate(poseStack);
        if (!this.skipDraw && !this.cubes.isEmpty()) {
            if (ModelCache.PARTS) {
                ModelCache.compilePart((ModelPart) (Object) this, this.cubes, poseStack.last(), buffer, lightCoords, overlayCoords, color);
            } else {
                this.compile(poseStack.last(), buffer, lightCoords, overlayCoords, color);
            }
        }
        for (ModelPart child : kids) {
            child.render(poseStack, buffer, lightCoords, overlayCoords, color);
        }
        poseStack.popPose();
    }
}
