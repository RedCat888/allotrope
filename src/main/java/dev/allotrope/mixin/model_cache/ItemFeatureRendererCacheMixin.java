package dev.allotrope.mixin.model_cache;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.allotrope.render.ItemQuadCache;
import net.minecraft.client.renderer.feature.ItemFeatureRenderer;
import net.minecraft.client.renderer.feature.RenderTypeFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Caches single-RenderType item submits inside {@link ItemFeatureRenderer#prepareMainSubmit}.
 */
@Mixin(ItemFeatureRenderer.class)
public abstract class ItemFeatureRendererCacheMixin extends RenderTypeFeatureRenderer<ItemFeatureRenderer.Submit> {
    @Unique private RenderType allotrope$itemType;
    @Unique private VertexConsumer allotrope$itemVc;
    @Unique private long allotrope$itemHash;
    @Unique private long allotrope$itemStartOffset;
    @Unique private int allotrope$itemStartVertices;

    @Inject(method = "prepareMainSubmit", at = @At("HEAD"), cancellable = true)
    private void allotrope$tryItemCache(ItemFeatureRenderer.Submit submit, CallbackInfo ci) {
        this.allotrope$itemType = null;
        this.allotrope$itemVc = null;
        RenderType type = ItemQuadCache.uniformRenderType(submit);
        if (type == null) {
            return;
        }
        VertexConsumer vc = this.getVertexBuilder(type);
        if (ItemQuadCache.tryReplay(submit, type, vc)) {
            ci.cancel();
            return;
        }
        if (vc instanceof BufferBuilder bb) {
            BufferBuilderAccess ba = (BufferBuilderAccess) bb;
            this.allotrope$itemType = type;
            this.allotrope$itemVc = vc;
            this.allotrope$itemHash = ItemQuadCache.lastKeyHash();
            this.allotrope$itemStartOffset = ((ByteBufferBuilderAccess) ba.allotrope$buffer()).allotrope$writeOffset();
            this.allotrope$itemStartVertices = ba.allotrope$vertices();
        }
    }

    @Inject(method = "prepareMainSubmit", at = @At("RETURN"))
    private void allotrope$storeItemCache(ItemFeatureRenderer.Submit submit, CallbackInfo ci) {
        RenderType type = this.allotrope$itemType;
        VertexConsumer vc = this.allotrope$itemVc;
        this.allotrope$itemType = null;
        this.allotrope$itemVc = null;
        if (type != null && vc != null) {
            ItemQuadCache.afterMiss(submit, type, vc, this.allotrope$itemHash, this.allotrope$itemStartOffset, this.allotrope$itemStartVertices);
        }
    }
}
