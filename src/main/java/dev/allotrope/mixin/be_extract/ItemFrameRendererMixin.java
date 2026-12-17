package dev.allotrope.mixin.be_extract;

import net.minecraft.client.renderer.entity.ItemFrameRenderer;
import net.minecraft.client.renderer.entity.state.ItemFrameRenderState;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.maps.MapId;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * {@code ItemFrameRenderer.extractRenderState} resolves the framed {@code ItemStack}'s full item model even when the
 * frame is empty or displays a filled map (whose map renderer completely replaces {@code state.item}). Skip item model
 * resolution in both cases.
 */
@Mixin(ItemFrameRenderer.class)
public abstract class ItemFrameRendererMixin<T extends ItemFrame> {
    @Redirect(method = "extractRenderState(Lnet/minecraft/world/entity/decoration/ItemFrame;Lnet/minecraft/client/renderer/entity/state/ItemFrameRenderState;F)V",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/item/ItemModelResolver;updateForNonLiving(Lnet/minecraft/client/renderer/item/ItemStackRenderState;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;Lnet/minecraft/world/entity/Entity;)V"))
    private void allotrope$skipUnusedItemModel(
            ItemModelResolver resolver,
            ItemStackRenderState itemState,
            ItemStack stack,
            ItemDisplayContext displayContext,
            Entity entity,
            T frame,
            ItemFrameRenderState renderState,
            float partialTicks
    ) {
        if (stack.isEmpty()) {
            itemState.clear();
            return;
        }
        MapId mapId = frame.getFramedMapId(stack);
        if (mapId != null && frame.level().getMapData(mapId) != null) {
            itemState.clear();
            return;
        }
        resolver.updateForNonLiving(itemState, stack, displayContext, entity);
    }
}
