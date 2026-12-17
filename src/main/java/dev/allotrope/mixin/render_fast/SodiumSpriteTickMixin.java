package dev.allotrope.mixin.render_fast;

import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.util.ArrayList;
import java.util.Iterator;
import net.caffeinemc.mods.sodium.api.texture.SpriteUtil;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.UniformBufferManager;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.BuilderTaskOutput;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.ChunkRenderList;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.SortedRenderLists;
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Identity-deduplicates visible terrain animated sprites per Sodium render-list revision so
 * {@code tickVisibleRenders} marks each unique animated sprite once per frame instead of rescanning thousands of
 * chunk sections (~9% of render-thread CPU in rd32 scenes). Loaded only when Sodium is present.
 */
@Mixin(value = RenderSectionManager.class, remap = false)
public abstract class SodiumSpriteTickMixin {
    @Shadow
    private SortedRenderLists renderLists;

    @Unique
    private SortedRenderLists allotrope$cachedLists;
    @Unique
    private TextureAtlasSprite[] allotrope$uniqueSprites;
    @Unique
    private boolean allotrope$dirty = true;

    @Inject(method = "tickVisibleRenders", at = @At("HEAD"), cancellable = true)
    private void allotrope$tickDedupedSprites(CallbackInfo ci) {
        SortedRenderLists current = this.renderLists;
        if (current == null) {
            return;
        }
        TextureAtlasSprite[] sprites = this.allotrope$uniqueSprites;
        if (this.allotrope$dirty || current != this.allotrope$cachedLists || sprites == null) {
            ReferenceOpenHashSet<TextureAtlasSprite> seen = new ReferenceOpenHashSet<>(32);
            Iterator<ChunkRenderList> it = current.iterator();
            while (it.hasNext()) {
                ChunkRenderList list = it.next();
                var region = list.getRegion();
                var secIt = list.sectionsWithSpritesIterator();
                if (secIt == null) {
                    continue;
                }
                while (secIt.hasNext()) {
                    TextureAtlasSprite[] secSprites = region.getAnimatedSprites(secIt.nextByteAsInt());
                    if (secSprites == null) {
                        continue;
                    }
                    for (TextureAtlasSprite s : secSprites) {
                        if (s != null) {
                            seen.add(s);
                        }
                    }
                }
            }
            sprites = seen.isEmpty() ? new TextureAtlasSprite[0] : seen.toArray(new TextureAtlasSprite[0]);
            this.allotrope$uniqueSprites = sprites;
            this.allotrope$cachedLists = current;
            this.allotrope$dirty = false;
        }
        SpriteUtil util = SpriteUtil.INSTANCE;
        for (TextureAtlasSprite sprite : sprites) {
            util.markSpriteActive(sprite);
        }
        ci.cancel();
    }

    @Inject(method = "processChunkBuildResults", at = @At("RETURN"))
    private void allotrope$dirtyAfterUpload(ArrayList<BuilderTaskOutput> results, Viewport viewport, UniformBufferManager uniforms, CallbackInfoReturnable<Integer> cir) {
        this.allotrope$dirty = true;
    }

    @Inject(method = "onChunkRemoved", at = @At("HEAD"))
    private void allotrope$dirtyOnChunkRemoved(int x, int z, CallbackInfo ci) {
        this.allotrope$dirty = true;
    }

    @Inject(method = "destroy", at = @At("HEAD"))
    private void allotrope$clearOnDestroy(CallbackInfo ci) {
        this.allotrope$dirty = true;
        this.allotrope$cachedLists = null;
        this.allotrope$uniqueSprites = null;
    }
}
