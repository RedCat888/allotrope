package dev.allotrope.render.staticbe;

import net.caffeinemc.mods.sodium.api.texture.SpriteUtil;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

/** Isolated helper so Sodium API classes are only loaded when Sodium is present. */
final class SodiumSpriteHelper {
    private SodiumSpriteHelper() {
    }

    static void markActive(TextureAtlasSprite[] sprites) {
        for (TextureAtlasSprite sprite : sprites) {
            SpriteUtil.INSTANCE.markSpriteActive(sprite);
        }
    }
}
