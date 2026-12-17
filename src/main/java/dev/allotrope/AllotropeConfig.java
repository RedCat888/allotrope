package dev.allotrope;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;

/**
 * Module switches. Each optimization lives in a mixin package {@code dev.allotrope.mixin.<module>...}; the module name is
 * the first package segment after {@code mixin}. A module is enabled when its key is true in
 * {@code config/allotrope.properties}, overridable per launch with {@code -Dallotrope.<module>=false} and globally with
 * {@code -Dallotrope.disable=true} (used by the benchmark harness to measure the "off" baseline with identical jars).
 *
 * <p>Loaded before mixins apply, so it must not touch any Minecraft class.
 */
public final class AllotropeConfig {
    private static final Map<String, Boolean> DEFAULTS = new LinkedHashMap<>();

    static {
        // Client rendering
        DEFAULTS.put("model_iter", true);      // allocation-free ModelPart child traversal
        DEFAULTS.put("nametag_attr", true);    // name-tag distance without per-frame attribute instantiation
        DEFAULTS.put("alloc_frame", false);    // experimental: frame-scoped pooling and allocation-free Pose.mulPose
        // Common / allocation
        DEFAULTS.put("memoize", true);         // allocation-free Util.memoize(BiFunction) lookups
        DEFAULTS.put("alloc_tick", false);     // experimental: inside-block effects, movement, and pathfinding allocations
        // Server tick
        DEFAULTS.put("effects", true);         // skip effect iteration for entities without effects
        DEFAULTS.put("be_extract", true);      // single chests skip the per-frame level lookup for their own lid state
        DEFAULTS.put("static_be", true);       // GPU-resident static block-entity geometry
        DEFAULTS.put("model_cache", true);     // replay vertex output of entity models whose inputs didn't change
        DEFAULTS.put("cube_instances", true);  // GPU cuboid instancing + instance-byte cache for living-entity models
        DEFAULTS.put("parallel_entities", true); // parallel entity visibility, extract, submit & single-pass cuboid emission
        DEFAULTS.put("entity_extract", true);  // fast renderer map, cached SCALE & flags, intra-tick entity light, zero-alloc frustum
        DEFAULTS.put("hud_cache", true);       // intra-tick 2D HUD extract & GPU mesh cache
        DEFAULTS.put("render_fast", true);     // zero-stream render pass setup and deduplicated animated sprite marking
        DEFAULTS.put("present", false);        // opt-in: presentation and swapchain controls when VSync is off
        // System / startup
        DEFAULTS.put("thread_priority", false); // opt-in: prioritize render thread over server and background workers
        DEFAULTS.put("fast_startup", false);   // opt-in: fast Unifont loader, instant splash dismissal, async init save
    }

    private static Map<String, Boolean> values;

    private AllotropeConfig() {
    }

    public static synchronized Map<String, Boolean> values() {
        if (values == null) {
            values = load();
        }
        return values;
    }

    public static boolean enabled(String module) {
        if (Boolean.getBoolean("allotrope.disable")) {
            return false;
        }
        String sys = System.getProperty("allotrope." + module);
        if (sys != null) {
            return Boolean.parseBoolean(sys);
        }
        return values().getOrDefault(module, Boolean.TRUE);
    }

    private static Map<String, Boolean> load() {
        Map<String, Boolean> map = new LinkedHashMap<>(DEFAULTS);
        Path file = Path.of("config", "allotrope.properties");
        Properties props = new Properties();
        if (Files.isRegularFile(file)) {
            try (Reader r = Files.newBufferedReader(file)) {
                props.load(r);
            } catch (IOException e) {
                System.err.println("[Allotrope] could not read " + file + ": " + e);
            }
        }
        for (String key : props.stringPropertyNames()) {
            map.put(key, Boolean.parseBoolean(props.getProperty(key).trim()));
        }
        boolean missing = DEFAULTS.keySet().stream().anyMatch(k -> !props.containsKey(k));
        if (missing) {
            try {
                Files.createDirectories(file.getParent());
                try (Writer w = Files.newBufferedWriter(file)) {
                    w.write("# Allotrope modules. Set to false to disable one; restart required.\n");
                    for (Map.Entry<String, Boolean> e : map.entrySet()) {
                        w.write(e.getKey() + "=" + e.getValue() + "\n");
                    }
                }
            } catch (IOException ignored) {
            }
        }
        return map;
    }

    /** Registers a module default; called from static init of {@link Modules}. */
    static void register(String module, boolean def) {
        DEFAULTS.put(module, def);
    }
}
