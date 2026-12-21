package dev.allotrope.mixin.entity_extract;

import dev.allotrope.util.EntityTypeRendererAccess;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceOpenHashMap;
import java.util.Map;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.entity.Avatar;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Caches each {@link EntityType}'s main {@link EntityRenderer} directly in a field on {@link EntityType} (via
 * {@link EntityTypeRendererAccess}) and replaces the backing map with an identity-hashed
 * {@link Reference2ReferenceOpenHashMap}. Eliminates {@code invokedynamic typeSwitch} and hash lookups on every
 * {@code getRenderer(Entity)} and {@code getRenderer(EntityRenderState)} call.
 */
@Mixin(EntityRenderDispatcher.class)
public abstract class EntityRenderDispatcherMixin {
    @Shadow
    private Map<EntityType<?>, EntityRenderer<?, ?>> renderers;

    @Inject(method = "onResourceManagerReload", at = @At("RETURN"))
    private void allotrope$useFastRendererMap(ResourceManager resourceManager, CallbackInfo ci) {
        if (this.renderers != null) {
            if (!(this.renderers instanceof Reference2ReferenceOpenHashMap<?, ?>)) {
                Reference2ReferenceOpenHashMap<EntityType<?>, EntityRenderer<?, ?>> fast =
                        new Reference2ReferenceOpenHashMap<>(this.renderers.size(), 0.5F);
                fast.putAll(this.renderers);
                this.renderers = fast;
            }
            for (Map.Entry<EntityType<?>, EntityRenderer<?, ?>> e : this.renderers.entrySet()) {
                if (e.getKey() instanceof EntityTypeRendererAccess acc) {
                    acc.allotrope$setMainRenderer(e.getValue());
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    @Inject(method = "getRenderer(Lnet/minecraft/world/entity/Entity;)Lnet/minecraft/client/renderer/entity/EntityRenderer;", at = @At("HEAD"), cancellable = true)
    private <T extends Entity> void allotrope$fastGetRendererByEntity(T entity, CallbackInfoReturnable<EntityRenderer<? super T, ?>> cir) {
        if (entity != null && !(entity instanceof Avatar) && entity.getType() instanceof EntityTypeRendererAccess acc) {
            Object cached = acc.allotrope$mainRenderer();
            if (cached != null) {
                cir.setReturnValue((EntityRenderer<? super T, ?>) cached);
            }
        }
    }

    @SuppressWarnings("unchecked")
    @Inject(method = "getRenderer(Lnet/minecraft/client/renderer/entity/state/EntityRenderState;)Lnet/minecraft/client/renderer/entity/EntityRenderer;", at = @At("HEAD"), cancellable = true)
    private <S extends EntityRenderState> void allotrope$fastGetRendererByState(S state, CallbackInfoReturnable<EntityRenderer<?, ? super S>> cir) {
        if (state != null && !(state instanceof AvatarRenderState) && state.entityType instanceof EntityTypeRendererAccess acc) {
            Object cached = acc.allotrope$mainRenderer();
            if (cached != null) {
                cir.setReturnValue((EntityRenderer<?, ? super S>) cached);
            }
        }
    }
}
