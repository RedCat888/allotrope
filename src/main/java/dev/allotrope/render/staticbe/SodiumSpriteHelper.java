package dev.allotrope.render.staticbe;

import net.caffeinemc.mods.sodium.api.texture.SpriteUtil;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

/** Isolated helper so Sodium API classes are only loaded when Sodium is present. */
public final class SodiumSpriteHelper {
    private SodiumSpriteHelper() {
    }

    public static void markActive(TextureAtlasSprite[] sprites) {
        for (TextureAtlasSprite sprite : sprites) {
            SpriteUtil.INSTANCE.markSpriteActive(sprite);
        }
    }
}
