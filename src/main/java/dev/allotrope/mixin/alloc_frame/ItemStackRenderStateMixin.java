package dev.allotrope.mixin.alloc_frame;

import net.minecraft.client.renderer.item.ItemStackRenderState;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Lazily allocates {@link ItemStackRenderState}'s {@code layers} array on first {@code ensureCapacity}/{@code newLayer}
 * call. Vanilla eagerly allocates {@code new LayerRenderState[]{new LayerRenderState()}} (including a {@code Matrix4f})
 * for every {@code ItemStackRenderState}, even on mobs whose head/hand item slots are empty.
 */
@Mixin(ItemStackRenderState.class)
public abstract class ItemStackRenderStateMixin {
    @Unique
    private static final ItemStackRenderState.LayerRenderState[] ALLOTROPE_EMPTY_LAYERS = new ItemStackRenderState.LayerRenderState[0];

    @Unique
    private static volatile @Nullable ItemStackRenderState.LayerRenderState allotrope$defaultLayer;

    @Shadow
    private ItemStackRenderState.LayerRenderState[] layers;

    @Redirect(
            method = "<init>",
            at = @At(value = "NEW", target = "(Lnet/minecraft/client/renderer/item/ItemStackRenderState;)Lnet/minecraft/client/renderer/item/ItemStackRenderState$LayerRenderState;")
    )
    private ItemStackRenderState.LayerRenderState allotrope$skipInitialLayerCtor(ItemStackRenderState outer) {
        ItemStackRenderState.LayerRenderState sentinel = allotrope$defaultLayer;
        if (sentinel == null) {
            sentinel = outer.new LayerRenderState();
            allotrope$defaultLayer = sentinel;
        }
        return sentinel;
    }

    @Inject(method = "<init>", at = @At("TAIL"))
    private void allotrope$setEmptyLayers(CallbackInfo ci) {
        this.layers = ALLOTROPE_EMPTY_LAYERS;
    }

    @Inject(method = "usesBlockLight", at = @At("HEAD"), cancellable = true)
    private void allotrope$fastUsesBlockLight(CallbackInfoReturnable<Boolean> cir) {
        if (this.layers.length == 0) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "firstLayer", at = @At("HEAD"), cancellable = true)
    private void allotrope$safeFirstLayer(CallbackInfoReturnable<ItemStackRenderState.LayerRenderState> cir) {
        if (this.layers.length == 0) {
            ItemStackRenderState.LayerRenderState fallback = allotrope$defaultLayer;
            if (fallback == null) {
                fallback = new ItemStackRenderState().new LayerRenderState();
                allotrope$defaultLayer = fallback;
            }
            cir.setReturnValue(fallback);
        }
    }
}
