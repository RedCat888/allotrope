package dev.allotrope.render;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Assigns compact 64-slot bitmask IDs ({@code 0..63}) to shader uniform names so {@code FrontendRenderPass.setUniform}
 * and {@code setPipeline} perform O(1) array indexing and bitwise {@code passMask & pipelineMask} dispatch with zero
 * linear scanning on the hot path.
 */
public final class UniformSlots {
    public static final int MAX_SLOTS = 64;

    // Pre-registered hot Minecraft 26.4 / RenderPearl / Sodium uniform names (compile-time interned literals)
    private static final String U0 = "DynamicTransforms";
    private static final String U1 = "Projection";
    private static final String U2 = "Fog";
    private static final String U3 = "Globals";
    private static final String U4 = "Sampler0";
    private static final String U5 = "Sampler1";
    private static final String U6 = "Sampler2";
    private static final String U7 = "Lighting";
    private static final String U8 = "ModelOffset";
    private static final String U9 = "ChunkSection";
    private static final String U10 = "LightmapInfo";
    private static final String U11 = "CloudFaces";
    private static final String U12 = "u_Globals";
    private static final String U13 = "u_SectionTimeInfo";
    private static final String U14 = "u_LightTex";
    private static final String U15 = "u_BlockTex";
    private static final String U16 = "u_RegionOffset";
    private static final String U17 = "Sampler3";

    private static final int BUILTIN_COUNT = 18;
    private static final String[] NAMES = new String[MAX_SLOTS];
    private static final ConcurrentHashMap<String, Integer> NAME_TO_SLOT = new ConcurrentHashMap<>(64);
    private static volatile int count = BUILTIN_COUNT;

    static {
        String[] builtins = {
                U0, U1, U2, U3, U4, U5, U6, U7, U8, U9, U10, U11,
                U12, U13, U14, U15, U16, U17
        };
        for (int i = 0; i < builtins.length; i++) {
            NAMES[i] = builtins[i];
            NAME_TO_SLOT.put(builtins[i], i);
        }
    }

    private UniformSlots() {
    }

    /** Fast lookup returning {@code 0..63} for a known uniform name, or {@code -1} if unregistered/overflow. */
    public static int slotOf(String name) {
        if (name == null) return -1;
        // Unrolled identity check for the hottest RenderPearl + Sodium uniforms (1-2 cycles on interned literals)
        if (name == U0) return 0;
        if (name == U1) return 1;
        if (name == U2) return 2;
        if (name == U3) return 3;
        if (name == U4) return 4;
        if (name == U5) return 5;
        if (name == U6) return 6;
        if (name == U7) return 7;
        if (name == U12) return 12;
        if (name == U13) return 13;
        if (name == U14) return 14;
        if (name == U15) return 15;
        if (name == U16) return 16;
        if (name == U8) return 8;
        if (name == U9) return 9;
        if (name == U10) return 10;
        if (name == U11) return 11;
        if (name == U17) return 17;
        // Fast identity scan over dynamically registered slots (at most 46)
        int n = count;
        String[] arr = NAMES;
        for (int i = BUILTIN_COUNT; i < n; i++) {
            if (arr[i] == name) return i;
        }
        // O(1) hash lookup for non-interned strings (eliminates O(N) String.equals loops!)
        Integer boxed = NAME_TO_SLOT.get(name);
        return boxed != null ? boxed : -1;
    }

    /** Registers (or retrieves) a slot ID for {@code name} (called at pipeline creation or cold first-seen uniform). */
    public static int register(String name) {
        int existing = slotOf(name);
        if (existing >= 0 || name == null) return existing;
        synchronized (UniformSlots.class) {
            existing = slotOf(name);
            if (existing >= 0) return existing;
            int n = count;
            if (n >= MAX_SLOTS) return -1;
            String interned = name.intern();
            NAMES[n] = interned;
            NAME_TO_SLOT.put(interned, n);
            count = n + 1;
            return n;
        }
    }

    public static String nameOf(int slot) {
        return NAMES[slot];
    }
}
