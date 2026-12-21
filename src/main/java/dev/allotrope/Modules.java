package dev.allotrope;

import net.fabricmc.loader.api.FabricLoader;

/**
 * Registry of Allotrope modules, their defaults, and their compatibility rules with other optimization mods.
 * When another mod already implements an equivalent (or conflicting) optimization, the overlapping Allotrope module
 * steps aside instead of double-patching the same code path.
 */
public final class Modules {
    private static boolean initialized;

    public static final boolean SODIUM = isLoaded("sodium");
    public static final boolean LITHIUM = isLoaded("lithium");
    public static final boolean MOONRISE = isLoaded("moonrise");
    public static final boolean C2ME = isLoaded("c2me");
    public static final boolean ENTITY_CULLING = isLoaded("entityculling");
    public static final boolean IMMEDIATELY_FAST = isLoaded("immediatelyfast");
    public static final boolean FERRITE_CORE = isLoaded("ferritecore");
    public static final boolean KRYPTON = isLoaded("krypton");

    private Modules() {
    }

    static synchronized void init() {
        if (initialized) {
            return;
        }
        initialized = true;
        AllotropeConfig.values();
    }

    private static boolean isLoaded(String id) {
        try {
            return FabricLoader.getInstance().isModLoaded(id);
        } catch (Throwable t) {
            return false;
        }
    }

    /** Per-mixin compatibility gate. Returning false skips the mixin. */
    static boolean compatible(String module, String mixinClassName) {
        if (mixinClassName.endsWith(".SodiumWorldRendererStaticBeMixin")
                || mixinClassName.endsWith(".SodiumSpriteTickMixin")
                || mixinClassName.endsWith(".SodiumEntityVisibleMixin")
                || mixinClassName.endsWith(".SodiumVisibleChunkCollectorMixin")
                || mixinClassName.endsWith(".SodiumRenderRegionFastMixin")
                || mixinClassName.endsWith(".SodiumSectionCacheCleanupMixin")) {
            return SODIUM;
        }
        if (mixinClassName.endsWith(".LevelExtractorStaticBeMixin")) {
            return !SODIUM; // Sodium replaces BE extraction; we hook Sodium directly instead
        }
        if (mixinClassName.endsWith(".InsideBlockEffectApplierMixin")) {
            return !LITHIUM; // Lithium lazily inits finalEffects (null until used) and already skips empty flushes
        }
        if (mixinClassName.endsWith(".WalkNodeEvaluatorMixin")) {
            return !LITHIUM; // Lithium rewrites WalkNodeEvaluator.getPathTypeFromState
        }
        if (mixinClassName.equals("dev.allotrope.mixin.alloc_frame.FrontendRenderPassMixin")
                || mixinClassName.equals("dev.allotrope.mixin.alloc_frame.SubmitNodeStorageMixin")) {
            return !AllotropeConfig.enabled("render_fast"); // superseded by render_fast equivalents
        }
        return true;
    }
}
