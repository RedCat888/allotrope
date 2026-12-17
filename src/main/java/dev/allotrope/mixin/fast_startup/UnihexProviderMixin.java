package dev.allotrope.mixin.fast_startup;

import dev.allotrope.util.FastUnihex;
import java.io.IOException;
import java.io.InputStream;
import net.minecraft.client.gui.font.providers.UnihexProvider;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(UnihexProvider.class)
public abstract class UnihexProviderMixin {
    @Inject(method = "readFromStream", at = @At("HEAD"), cancellable = true)
    private static void allotrope$fastReadFromStream(InputStream input, UnihexProvider.ReaderOutput output, CallbackInfo ci) throws IOException {
        FastUnihex.readFromStream(input, output);
        ci.cancel();
    }
}
