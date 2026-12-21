package dev.allotrope.mixin.render_fast;

import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import java.util.Map;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Identity-first flat-array lookup for {@link VertexFormat#getElement(String)} and {@link VertexFormat#contains(String)},
 * eliminating repeated {@code Object2ObjectArrayMap.get -> Objects.equals -> String.equals} on every {@code BufferBuilder}
 * construction.
 */
@Mixin(VertexFormat.class)
public abstract class VertexFormatFastMixin {
    @Shadow @Final private Map<String, VertexFormatElement> elements;

    @Unique private String[] allotrope$keys;
    @Unique private VertexFormatElement[] allotrope$vals;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void allotrope$buildElementLookup(CallbackInfo ci) {
        Map<String, VertexFormatElement> map = this.elements;
        int n = map.size();
        String[] ks = new String[n];
        VertexFormatElement[] vs = new VertexFormatElement[n];
        int i = 0;
        for (Map.Entry<String, VertexFormatElement> e : map.entrySet()) {
            ks[i] = e.getKey().intern();
            vs[i] = e.getValue();
            i++;
        }
        this.allotrope$keys = ks;
        this.allotrope$vals = vs;
    }

    @Inject(method = "getElement", at = @At("HEAD"), cancellable = true)
    private void allotrope$fastGetElement(String name, CallbackInfoReturnable<VertexFormatElement> cir) {
        String[] ks = this.allotrope$keys;
        if (ks == null || name == null) return;
        VertexFormatElement[] vs = this.allotrope$vals;
        int n = ks.length;
        for (int i = 0; i < n; i++) {
            if (ks[i] == name) {
                cir.setReturnValue(vs[i]);
                return;
            }
        }
        for (int i = 0; i < n; i++) {
            if (name.equals(ks[i])) {
                cir.setReturnValue(vs[i]);
                return;
            }
        }
        cir.setReturnValue(null);
    }

    @Inject(method = "contains", at = @At("HEAD"), cancellable = true)
    private void allotrope$fastContains(String name, CallbackInfoReturnable<Boolean> cir) {
        String[] ks = this.allotrope$keys;
        if (ks == null || name == null) return;
        int n = ks.length;
        for (int i = 0; i < n; i++) {
            if (ks[i] == name) {
                cir.setReturnValue(Boolean.TRUE);
                return;
            }
        }
        for (int i = 0; i < n; i++) {
            if (name.equals(ks[i])) {
                cir.setReturnValue(Boolean.TRUE);
                return;
            }
        }
        cir.setReturnValue(Boolean.FALSE);
    }
}
