package dev.allotrope.mixin.entity_extract;

import it.unimi.dsi.fastutil.objects.Reference2ReferenceOpenHashMap;
import java.util.Map;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.entity.EntityType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replaces the Guava {@code ImmutableMap} backing {@link EntityRenderDispatcher#renderers} with an identity-hashed
 * {@link Reference2ReferenceOpenHashMap}. {@code getRenderer} is called 3 times per visible entity per frame
 * (shouldRender, extractEntity, submit).
 */
@Mixin(EntityRenderDispatcher.class)
public abstract class EntityRenderDispatcherMixin {
    @Shadow
    private Map<EntityType<?>, EntityRenderer<?, ?>> renderers;

    @Inject(method = "onResourceManagerReload", at = @At("RETURN"))
    private void allotrope$useFastRendererMap(ResourceManager resourceManager, CallbackInfo ci) {
        if (this.renderers != null && !(this.renderers instanceof Reference2ReferenceOpenHashMap<?, ?>)) {
            Reference2ReferenceOpenHashMap<EntityType<?>, EntityRenderer<?, ?>> fast =
                    new Reference2ReferenceOpenHashMap<>(this.renderers.size(), 0.5F);
            fast.putAll(this.renderers);
            this.renderers = fast;
        }
    }
}
