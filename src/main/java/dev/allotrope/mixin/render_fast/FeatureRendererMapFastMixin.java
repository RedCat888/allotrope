package dev.allotrope.mixin.render_fast;

import java.util.List;
import net.minecraft.client.renderer.feature.FeatureRenderer;
import net.minecraft.client.renderer.feature.FeatureRendererMap;
import net.minecraft.client.renderer.feature.FeatureRendererType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Caches a compact immutable {@link List} of non-null {@link FeatureRenderer}s on {@link FeatureRendererMap}
 * (rebuilt only on {@link #put}, which runs once at startup), eliminating Guava {@code Iterables.filter} and
 * {@code Iterators$5.computeNext} allocations twice per frame in {@code prepareFrameWithContext} and {@code close}.
 */
@Mixin(FeatureRendererMap.class)
public abstract class FeatureRendererMapFastMixin {
    @Shadow private FeatureRenderer<?>[] renderers;

    @Unique private List<FeatureRenderer<?>> allotrope$values = List.of();

    @Inject(method = "put", at = @At("TAIL"))
    private void allotrope$rebuildValues(FeatureRendererType<?> type, FeatureRenderer<?> renderer, CallbackInfo ci) {
        FeatureRenderer<?>[] arr = this.renderers;
        int count = 0;
        for (FeatureRenderer<?> r : arr) {
            if (r != null) count++;
        }
        if (count == 0) {
            this.allotrope$values = List.of();
            return;
        }
        FeatureRenderer<?>[] compact = new FeatureRenderer<?>[count];
        int idx = 0;
        for (FeatureRenderer<?> r : arr) {
            if (r != null) compact[idx++] = r;
        }
        this.allotrope$values = List.of(compact);
    }

    @Inject(method = "values", at = @At("HEAD"), cancellable = true)
    private void allotrope$fastValues(CallbackInfoReturnable<Iterable<FeatureRenderer<?>>> cir) {
        cir.setReturnValue(this.allotrope$values);
    }
}
