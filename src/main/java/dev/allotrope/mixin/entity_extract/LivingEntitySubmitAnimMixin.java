package dev.allotrope.mixin.entity_extract;

import java.util.List;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.PigRenderer;
import net.minecraft.client.renderer.entity.SheepRenderer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.layers.SheepWoolLayer;
import net.minecraft.client.renderer.entity.layers.SheepWoolUndercoatLayer;
import net.minecraft.client.renderer.entity.layers.SimpleEquipmentLayer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Skips the duplicate {@link EntityModel#setupAnim(Object)} call in {@link LivingEntityRenderer#submit}
 * for stock {@link PigRenderer} and {@link SheepRenderer} when only their stock vanilla layers are attached.
 * Those layers use their own models and never read the parent model's pose; {@code ModelFeatureRenderer}
 * still runs {@code setupAnim} during model preparation.
 */
@Mixin(LivingEntityRenderer.class)
public abstract class LivingEntitySubmitAnimMixin {
    @Shadow @Final protected List<RenderLayer<?, ?>> layers;

    @Unique private int allotrope$skipSubmitAnim = -1; // -1 unknown, 0 false, 1 true

    @Unique
    private boolean allotrope$canSkipSubmitAnim() {
        int cached = this.allotrope$skipSubmitAnim;
        if (cached >= 0) {
            return cached == 1;
        }
        Class<?> cls = this.getClass();
        boolean ok = false;
        if (cls == PigRenderer.class) {
            ok = !this.layers.isEmpty();
            for (RenderLayer<?, ?> layer : this.layers) {
                if (layer.getClass() != SimpleEquipmentLayer.class) {
                    ok = false;
                    break;
                }
            }
        } else if (cls == SheepRenderer.class) {
            ok = !this.layers.isEmpty();
            for (RenderLayer<?, ?> layer : this.layers) {
                Class<?> lc = layer.getClass();
                if (lc != SheepWoolLayer.class && lc != SheepWoolUndercoatLayer.class) {
                    ok = false;
                    break;
                }
            }
        }
        this.allotrope$skipSubmitAnim = ok ? 1 : 0;
        return ok;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    @Redirect(
            method = "submit(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/model/EntityModel;setupAnim(Ljava/lang/Object;)V"
            )
    )
    private void allotrope$skipDuplicateSubmitAnim(EntityModel model, Object state) {
        if (!this.allotrope$canSkipSubmitAnim()) {
            model.setupAnim(state);
        }
    }
}
