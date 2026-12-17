package dev.allotrope.mixin.parallel_entities;

import dev.allotrope.render.instances.ParallelEntityPipeline;
import java.util.Map;
import java.util.function.Supplier;
import net.minecraft.client.gui.Font;
import net.minecraft.client.model.geom.EntityModelSet;
import net.minecraft.client.renderer.MapRenderer;
import net.minecraft.client.renderer.PlayerSkinRenderCache;
import net.minecraft.client.renderer.block.BlockModelResolver;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.resources.model.EquipmentAssetManager;
import net.minecraft.client.resources.model.sprite.AtlasManager;
import net.minecraft.client.resources.palette.PalettedTextureManager;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.entity.EntityType;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Builds per-worker {@link EntityRenderer} replica maps whenever entity renderers reload. */
@Mixin(EntityRenderDispatcher.class)
public abstract class EntityRenderDispatcherReplicasMixin {
    @Shadow private Map<EntityType<?>, EntityRenderer<?, ?>> renderers;
    @Shadow @Final private BlockModelResolver blockModelResolver;
    @Shadow @Final private ItemModelResolver itemModelResolver;
    @Shadow @Final private MapRenderer mapRenderer;
    @Shadow @Final private Supplier<EntityModelSet> entityModels;
    @Shadow @Final private EquipmentAssetManager equipmentAssets;
    @Shadow @Final private AtlasManager atlasManager;
    @Shadow @Final private Font font;
    @Shadow @Final private PlayerSkinRenderCache playerSkinRenderCache;
    @Shadow @Final private PalettedTextureManager palettedTextures;

    @Inject(method = "onResourceManagerReload", at = @At("RETURN"))
    private void allotrope$buildWorkerReplicas(ResourceManager resourceManager, CallbackInfo ci) {
        EntityRendererProvider.Context ctx = new EntityRendererProvider.Context(
                (EntityRenderDispatcher) (Object) this,
                this.blockModelResolver,
                this.itemModelResolver,
                this.mapRenderer,
                resourceManager,
                this.entityModels.get(),
                this.equipmentAssets,
                this.atlasManager,
                this.font,
                this.playerSkinRenderCache,
                this.palettedTextures
        );
        ParallelEntityPipeline.rebuildReplicas(ctx, this.renderers);
    }
}
