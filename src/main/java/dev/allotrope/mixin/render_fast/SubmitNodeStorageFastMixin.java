package dev.allotrope.mixin.render_fast;

import it.unimi.dsi.fastutil.ints.Int2ObjectAVLTreeMap;
import java.util.List;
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
 * Caches {@code order(0)} in {@link SubmitNodeStorage} (eliminating per-submit {@code Int2ObjectAVLTreeMap.findKey}
 * lookups) and fast-paths {@link SubmitNodeStorage#drainPhases} without {@code Collection.removeIf} / iterator churn
 * in the common single-order case.
 */
@Mixin(SubmitNodeStorage.class)
public abstract class SubmitNodeStorageFastMixin {
    @Shadow @Final private Int2ObjectAVLTreeMap<SubmitNodeCollection> submitsPerOrder;
    @Shadow @Final private TranslucentFeatureRenderPhase seeThrough;
    @Shadow private boolean useImprovedTransparency;

    @Unique
    private @Nullable SubmitNodeCollection allotrope$order0;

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
                this.submitsPerOrder.put(0, c);
            }
            this.allotrope$order0 = c;
            cir.setReturnValue(c);
            return;
        }
        SubmitNodeCollection c = this.submitsPerOrder.get(order);
        if (c == null) {
            c = new SubmitNodeCollection(this.useImprovedTransparency, this.seeThrough);
            this.submitsPerOrder.put(order, c);
        }
        cir.setReturnValue(c);
    }

    @Inject(method = "drainPhases", at = @At("HEAD"), cancellable = true)
    private void allotrope$fastDrainPhases(Consumer<FeatureRenderPhase<?>> consumer, CallbackInfo ci) {
        Int2ObjectAVLTreeMap<SubmitNodeCollection> map = this.submitsPerOrder;
        int mapSize = map.size();
        if (mapSize == 0) {
            if (!this.seeThrough.isEmpty()) {
                consumer.accept(this.seeThrough);
            }
            ci.cancel();
            return;
        }
        if (mapSize == 1 && this.allotrope$order0 != null) {
            SubmitNodeCollection c = this.allotrope$order0;
            List<FeatureRenderPhase<?>> phases = c.allPhases();
            boolean allEmpty = true;
            for (int i = 0, n = phases.size(); i < n; i++) {
                FeatureRenderPhase<?> phase = phases.get(i);
                if (!phase.isEmpty()) {
                    consumer.accept(phase);
                    allEmpty = false;
                }
            }
            if (allEmpty) {
                map.remove(0);
                this.allotrope$order0 = null;
            }
            if (!this.seeThrough.isEmpty()) {
                consumer.accept(this.seeThrough);
            }
            ci.cancel();
        }
    }

    @Inject(method = "drainPhases", at = @At("TAIL"))
    private void allotrope$afterFallbackDrain(Consumer<FeatureRenderPhase<?>> consumer, CallbackInfo ci) {
        if (this.allotrope$order0 != null && this.submitsPerOrder.get(0) != this.allotrope$order0) {
            this.allotrope$order0 = null;
        }
    }

    @Inject(method = "setUseImprovedTransparency", at = @At("TAIL"))
    private void allotrope$onTransparencyChange(boolean useImprovedTransparency, CallbackInfo ci) {
        this.allotrope$order0 = null;
    }
}
