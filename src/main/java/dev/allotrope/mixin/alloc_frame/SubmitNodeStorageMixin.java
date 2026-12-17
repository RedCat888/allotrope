package dev.allotrope.mixin.alloc_frame;

import dev.allotrope.render.FramePosePool;
import it.unimi.dsi.fastutil.ints.Int2ObjectAVLTreeMap;
import java.util.function.Consumer;
import net.minecraft.client.renderer.SubmitNodeCollection;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.feature.phase.FeatureRenderPhase;
import net.minecraft.client.renderer.feature.phase.TranslucentFeatureRenderPhase;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Owns a {@link FramePosePool} per {@link SubmitNodeStorage}, attaches it to created {@link SubmitNodeCollection}s,
 * and caches {@code order(0)} to avoid per-submit AVL tree lookups and capturing lambda allocations.
 */
@Mixin(SubmitNodeStorage.class)
public abstract class SubmitNodeStorageMixin implements FramePosePool.StoragePoolHolder {
    @Shadow
    @Final
    private Int2ObjectAVLTreeMap<SubmitNodeCollection> submitsPerOrder;

    @Shadow
    @Final
    private TranslucentFeatureRenderPhase seeThrough;

    @Shadow
    private boolean useImprovedTransparency;

    @Unique
    private final FramePosePool allotrope$posePool = new FramePosePool();

    @Unique
    private @Nullable SubmitNodeCollection allotrope$order0;

    @Override
    public FramePosePool allotrope$posePool() {
        return this.allotrope$posePool;
    }

    @Inject(method = "order", at = @At("HEAD"), cancellable = true)
    private void allotrope$fastOrder(int order, CallbackInfoReturnable<SubmitNodeCollection> cir) {
        if (order == 0) {
            SubmitNodeCollection c = this.allotrope$order0;
            if (c != null) {
                cir.setReturnValue(c);
                return;
            }
            c = this.submitsPerOrder.get(0);
            if (c == null) {
                c = new SubmitNodeCollection(this.useImprovedTransparency, this.seeThrough);
                ((FramePosePool.CollectionPoolHolder) c).allotrope$setPosePool(this.allotrope$posePool);
                this.submitsPerOrder.put(0, c);
            }
            this.allotrope$order0 = c;
            cir.setReturnValue(c);
            return;
        }
        SubmitNodeCollection c = this.submitsPerOrder.get(order);
        if (c == null) {
            c = new SubmitNodeCollection(this.useImprovedTransparency, this.seeThrough);
            ((FramePosePool.CollectionPoolHolder) c).allotrope$setPosePool(this.allotrope$posePool);
            this.submitsPerOrder.put(order, c);
        }
        cir.setReturnValue(c);
    }

    @Inject(method = "setUseImprovedTransparency", at = @At("TAIL"))
    private void allotrope$onTransparencyChange(boolean useImprovedTransparency, CallbackInfo ci) {
        this.allotrope$order0 = null;
    }

    @Inject(method = "drainPhases", at = @At("TAIL"))
    private void allotrope$onDrainPhases(Consumer<FeatureRenderPhase<?>> consumer, CallbackInfo ci) {
        // drainPhases removes empty collections from submitsPerOrder; drop cached order(0) if evicted.
        if (this.allotrope$order0 != null && this.submitsPerOrder.get(0) != this.allotrope$order0) {
            this.allotrope$order0 = null;
        }
    }
}
