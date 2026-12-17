package dev.allotrope.mixin.fast_startup;

import net.minecraft.client.server.IntegratedServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Avoids blocking integrated-server startup on a synchronous three-dimension disk flush in
 * {@link IntegratedServer#initServer()}. {@code level.dat} is still written immediately and dirty data is scheduled
 * asynchronously on the IO pool; shutdown always performs a synchronous flush.
 */
@Mixin(IntegratedServer.class)
public abstract class IntegratedServerStartupMixin {
    @Unique
    private static final boolean ALLOTROPE_ASYNC_INIT_SAVE = !"false".equals(System.getProperty("allotrope.startup.async_init_save"));

    @Redirect(
            method = "initServer",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/server/IntegratedServer;saveEverything(ZZZ)Z")
    )
    private boolean allotrope$asyncInitSave(IntegratedServer server, boolean silent, boolean flush, boolean force) {
        return server.saveEverything(silent, !ALLOTROPE_ASYNC_INIT_SAVE && flush, force);
    }
}
