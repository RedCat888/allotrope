package dev.allotrope.mixin.alloc_frame;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import net.minecraft.client.renderer.feature.submit.SubmitNode;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Avoids {@code ArrayList.addAll(Collection)} allocating a temporary {@code Object[]} via {@code Collection.toArray()}
 * when draining feature submit lists into {@code PreparedFrame.allSubmits}.
 */
@Mixin(targets = "net.minecraft.client.renderer.feature.FeatureRenderDispatcher$PhaseSubmitGrouper")
public abstract class PhaseSubmitGrouperMixin {
    @Redirect(
            method = "acceptFeatureGroup",
            at = @At(value = "INVOKE", target = "Ljava/util/List;addAll(Ljava/util/Collection;)Z")
    )
    private boolean allotrope$addAllNoCopy(List<SubmitNode> dst, Collection<? extends SubmitNode> src) {
        if (src instanceof List<? extends SubmitNode> list) {
            int n = list.size();
            if (n == 0) {
                return false;
            }
            if (dst instanceof ArrayList<SubmitNode> al) {
                al.ensureCapacity(al.size() + n);
            }
            for (int i = 0; i < n; i++) {
                dst.add(list.get(i));
            }
            return true;
        }
        return dst.addAll(src);
    }
}
