package dev.allotrope.mixin.memoize;

import dev.allotrope.util.FastMemoBiFunction;
import java.util.function.BiFunction;
import net.minecraft.util.Util;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * {@code Util.memoize(BiFunction)} allocates a {@code Pair} key and a capturing lambda on every call, even on cache
 * hits. It backs hot per-frame lookups such as {@code RenderTypes.entityCutout(texture, outline)}. We return a
 * two-level concurrent cache with an allocation-free hit path; the computed values and their caching are identical.
 */
@Mixin(Util.class)
public abstract class UtilMemoizeMixin {
    @Inject(method = "memoize(Ljava/util/function/BiFunction;)Ljava/util/function/BiFunction;", at = @At("HEAD"), cancellable = true)
    private static <T, U, R> void allotrope$memoize(BiFunction<T, U, R> function, CallbackInfoReturnable<BiFunction<T, U, R>> cir) {
        cir.setReturnValue(new FastMemoBiFunction<>(function));
    }
}
