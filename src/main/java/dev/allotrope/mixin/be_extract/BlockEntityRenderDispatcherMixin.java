package dev.allotrope.mixin.be_extract;

import it.unimi.dsi.fastutil.objects.Reference2ReferenceOpenHashMap;
import java.util.Map;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.level.block.entity.BlockEntityType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replaces the Guava {@code RegularImmutableMap} behind {@code BlockEntityRenderDispatcher.getRenderer} with a
 * reference-equality {@link Reference2ReferenceOpenHashMap}. {@code BlockEntityType} instances are registry singletons,
 * and {@code getRenderer} is called 2-3 times per dynamic block entity per frame (EntityCulling + extraction + submit).
 */
@Mixin(BlockEntityRenderDispatcher.class)
public abstract class BlockEntityRenderDispatcherMixin {
    @Shadow
    private Map<BlockEntityType<?>, BlockEntityRenderer<?, ?>> renderers;

    @Inject(method = "onResourceManagerReload", at = @At("RETURN"))
    private void allotrope$fastRendererMap(ResourceManager resourceManager, CallbackInfo ci) {
        if (this.renderers != null && !this.renderers.isEmpty()) {
            this.renderers = new Reference2ReferenceOpenHashMap<>(this.renderers);
        }
    }
}
