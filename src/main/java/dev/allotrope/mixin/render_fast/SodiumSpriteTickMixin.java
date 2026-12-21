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
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Identity-deduplicates visible terrain animated sprites per Sodium render-list revision and runs the scan/mark at
 * most once per 20 Hz client tick (animated textures only advance on client ticks, never intra-tick), reusing a single
 * scratch set with zero per-frame allocations. Loaded only when Sodium is present.
 */
@Mixin(value = RenderSectionManager.class, remap = false)
public abstract class SodiumSpriteTickMixin {
    @Unique
    private static final TextureAtlasSprite[] EMPTY_SPRITES = new TextureAtlasSprite[0];

    @Shadow
    private SortedRenderLists renderLists;

    @Unique
    private final ReferenceOpenHashSet<TextureAtlasSprite> allotrope$seenScratch = new ReferenceOpenHashSet<>(32);
    @Unique
    private SortedRenderLists allotrope$cachedLists;
    @Unique
    private TextureAtlasSprite[] allotrope$uniqueSprites;
    @Unique
    private boolean allotrope$dirty = true;
    @Unique
    private long allotrope$lastMarkedTick = Long.MIN_VALUE;

    @Inject(method = "tickVisibleRenders", at = @At("HEAD"), cancellable = true)
    private void allotrope$tickDedupedSprites(CallbackInfo ci) {
        SortedRenderLists current = this.renderLists;
        if (current == null) {
            return;
        }
        ClientLevel level = Minecraft.getInstance().level;
        long tick = level != null ? level.getGameTime() : Long.MIN_VALUE;
        TextureAtlasSprite[] sprites = this.allotrope$uniqueSprites;

        // Animated texture atlases only tick once per 20 Hz client tick: if we already marked this tick and the
        // visible render-list hasn't changed, skip redundant rescanning and marking intra-tick.
        if (tick != Long.MIN_VALUE && tick == this.allotrope$lastMarkedTick
                && !this.allotrope$dirty && current == this.allotrope$cachedLists && sprites != null) {
            ci.cancel();
            return;
        }

        if (this.allotrope$dirty || current != this.allotrope$cachedLists || sprites == null) {
            // Even when chunks finish compiling mid-tick during fast movement, throttle full-scene rescans to 20 Hz
            if (tick != Long.MIN_VALUE && tick == this.allotrope$lastMarkedTick && sprites != null) {
                ci.cancel();
                return;
            }
            ReferenceOpenHashSet<TextureAtlasSprite> seen = this.allotrope$seenScratch;
            seen.clear();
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
            sprites = seen.isEmpty() ? EMPTY_SPRITES : seen.toArray(EMPTY_SPRITES);
            this.allotrope$uniqueSprites = sprites;
            this.allotrope$cachedLists = current;
            this.allotrope$dirty = false;
        }
        SpriteUtil util = SpriteUtil.INSTANCE;
        for (TextureAtlasSprite sprite : sprites) {
            util.markSpriteActive(sprite);
        }
        this.allotrope$lastMarkedTick = tick;
        ci.cancel();
    }

    @Inject(method = "processChunkBuildResults", at = @At("RETURN"))
    private void allotrope$dirtyAfterUpload(ArrayList<BuilderTaskOutput> results, Viewport viewport, UniformBufferManager uniforms, CallbackInfoReturnable<Integer> cir) {
        if (!results.isEmpty()) {
            this.allotrope$dirty = true;
        }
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
        this.allotrope$lastMarkedTick = Long.MIN_VALUE;
        this.allotrope$seenScratch.clear();
    }
}
