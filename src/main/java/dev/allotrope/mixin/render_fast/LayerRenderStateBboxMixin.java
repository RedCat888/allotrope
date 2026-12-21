package dev.allotrope.mixin.render_fast;

import dev.allotrope.util.LayerRenderStateAccess;
import java.util.function.Supplier;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.resources.model.cuboid.ItemTransform;
import org.joml.Matrix4fc;
import org.joml.Vector3fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ItemStackRenderState.LayerRenderState.class)
public abstract class LayerRenderStateBboxMixin implements LayerRenderStateAccess {
    @Shadow private Supplier<Vector3fc[]> extents;
    @Shadow private ItemTransform itemTransform;
    @Unique private boolean allotrope$hasLocalTransform;

    @Inject(method = "setLocalTransform", at = @At("HEAD"))
    private void allotrope$markLocalTransform(Matrix4fc transform, CallbackInfo ci) {
        this.allotrope$hasLocalTransform = true;
    }

    @Inject(method = "clear", at = @At("TAIL"))
    private void allotrope$clearLocalTransform(CallbackInfo ci) {
        this.allotrope$hasLocalTransform = false;
    }

    @Override
    public Supplier<Vector3fc[]> allotrope$extents() {
        return this.extents;
    }

    @Override
    public ItemTransform allotrope$itemTransform() {
        return this.itemTransform;
    }

    @Override
    public boolean allotrope$hasLocalTransform() {
        return this.allotrope$hasLocalTransform;
    }
}
