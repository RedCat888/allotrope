package dev.allotrope.render;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.allotrope.mixin.model_cache.BufferBuilderAccess;
import dev.allotrope.mixin.model_cache.ByteBufferBuilderAccess;
import dev.allotrope.mixin.model_cache.PoseAccess;
import java.util.Arrays;
import java.util.List;
import net.minecraft.client.renderer.feature.ItemFeatureRenderer;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryUtil;

/**
 * Memoizes vertex bytes emitted by {@link ItemFeatureRenderer#prepareMainSubmit} for single-RenderType item submits
 * (held items, item frames, stationary dropped items, 3D HUD items). Eliminates repeated CPU
 * {@code BakedModelEncoder.writeQuadVertices} work (~7.4% of normal-play render thread).
 */
public final class ItemQuadCache {
    public static boolean enabled = true;
    private static final boolean CACHE_ON = !Boolean.getBoolean("allotrope.item_cache.off");
    private static final int MAX_ENTRIES = 8192;
    private static final long MAX_BYTES = 16L * 1024 * 1024;
    private static final int EVICT_FRAMES = 120;
    private static final int SEEN_MASK = (1 << 14) - 1;

    private static Entry[] table = new Entry[512];
    private static int size;
    private static long bytesCached;
    private static long frame = 1;
    private static int[] key = new int[64];
    private static int keyLen;
    private static long lastHash;
    private static float tx, ty, tz;
    private static final long[] seenPrev = new long[SEEN_MASK + 1];
    private static final long[] seenCur = new long[SEEN_MASK + 1];

    private static final class Entry {
        Object quads;
        RenderType type;
        long hash;
        int[] key;
        long address;
        int capacity;
        int vertices;
        int bytes;
        int stride;
        float tx, ty, tz;
        long lastUsed;
    }

    private ItemQuadCache() {
    }

    public static void endFrame() {
        if (!CACHE_ON) return;
        frame++;
        if ((frame & 63) == 0 && size > 0) {
            long cutoff = frame - EVICT_FRAMES;
            Entry[] t = table;
            for (int i = 0; i < t.length; i++) {
                Entry e = t[i];
                if (e != null && e.lastUsed < cutoff) {
                    if (e.address != 0) {
                        MemoryUtil.nmemFree(e.address);
                        bytesCached -= e.capacity;
                        e.address = 0;
                    }
                    t[i] = null;
                    size--;
                    rehashCluster(t, i);
                }
            }
        }
    }

    private static void rehashCluster(Entry[] t, int hole) {
        int mask = t.length - 1;
        for (int i = (hole + 1) & mask; t[i] != null; i = (i + 1) & mask) {
            Entry e = t[i];
            int ideal = (int) e.hash & mask;
            if (((i - ideal) & mask) >= ((i - hole) & mask)) {
                t[hole] = e;
                t[i] = null;
                hole = i;
            }
        }
    }

    /** Returns the uniform RenderType if all quads share one (non-SPECIAL foil), or null if mixed/empty. */
    public static RenderType uniformRenderType(ItemFeatureRenderer.Submit submit) {
        if (!enabled || !CACHE_ON) return null;
        ItemStackRenderState.FoilType foil = submit.foilType();
        if (foil == ItemStackRenderState.FoilType.SPECIAL) return null;
        List<BakedQuad> quads = submit.quads();
        int n = quads.size();
        if (n == 0) return null;
        RenderType first = renderTypeFor(quads.get(0).materialInfo(), foil);
        for (int i = 1; i < n; i++) {
            if (renderTypeFor(quads.get(i).materialInfo(), foil) != first) {
                return null;
            }
        }
        return first;
    }

    private static RenderType renderTypeFor(BakedQuad.MaterialInfo mat, ItemStackRenderState.FoilType foil) {
        return foil == ItemStackRenderState.FoilType.STANDARD ? mat.itemGlintRenderType() : mat.itemRenderType();
    }

    /** Tries to replay cached item vertices. Returns true on hit; on miss, populates scratch key for {@link #afterMiss}. */
    public static boolean tryReplay(ItemFeatureRenderer.Submit submit, RenderType type, VertexConsumer vc) {
        if (!(vc instanceof BufferBuilder bb)) return false;
        BufferBuilderAccess ba = (BufferBuilderAccess) bb;
        int stride = ba.allotrope$vertexSize();
        if (stride < 12 || (stride & 3) != 0 || ba.allotrope$elementsToFill() != 0 || !ba.allotrope$building()) {
            return false;
        }
        var fmt = ba.allotrope$format();
        if (fmt != DefaultVertexFormat.ENTITY && fmt != DefaultVertexFormat.BLOCK) {
            return false;
        }
        List<BakedQuad> quads = submit.quads();
        long hash = buildKey(submit);
        hash = hash * 31 + System.identityHashCode(quads);
        hash = hash * 31 + System.identityHashCode(type);
        lastHash = hash;
        Entry hit = find(quads, type, hash, key, keyLen);
        if (hit != null && hit.stride == stride) {
            hit.lastUsed = frame;
            replay(ba, hit, tx, ty, tz);
            return true;
        }
        return false;
    }

    public static long lastKeyHash() {
        return lastHash;
    }

    public static void afterMiss(
            ItemFeatureRenderer.Submit submit,
            RenderType type,
            VertexConsumer vc,
            long hash,
            long startOffset,
            int startVertices
    ) {
        if (!(vc instanceof BufferBuilder bb)) return;
        BufferBuilderAccess ba = (BufferBuilderAccess) bb;
        var fmt = ba.allotrope$format();
        if (fmt != DefaultVertexFormat.ENTITY && fmt != DefaultVertexFormat.BLOCK) return;
        int stride = ba.allotrope$vertexSize();
        int count = ba.allotrope$vertices() - startVertices;
        if (count <= 0) return;

        int slot = (int) (hash ^ (hash >>> 32)) & SEEN_MASK;
        long tag = (hash == 0 ? 1L : hash);
        boolean seenBefore = seenPrev[slot] == tag || seenCur[slot] == tag;
        seenPrev[slot] = seenCur[slot];
        seenCur[slot] = tag;
        if (!seenBefore) return;

        ByteBufferBuilderAccess buf = (ByteBufferBuilderAccess) ba.allotrope$buffer();
        long bytes = buf.allotrope$writeOffset() - startOffset;
        if (bytes <= 0 || bytes != (long) count * stride) return;
        if (bytesCached + bytes > MAX_BYTES || size >= MAX_ENTRIES) return;

        store(submit.quads(), type, hash, Arrays.copyOf(key, keyLen), buf.allotrope$pointer() + startOffset, count, (int) bytes, stride, tx, ty, tz);
    }

    private static void replay(BufferBuilderAccess ba, Entry e, float ntx, float nty, float ntz) {
        long dst = ba.allotrope$buffer().reserve(e.bytes);
        int stride = e.stride;
        float dx = ntx - e.tx, dy = nty - e.ty, dz = ntz - e.tz;
        if (ModelCache.EXACT || (dx == 0.0F && dy == 0.0F && dz == 0.0F)) {
            MemoryUtil.memCopy(e.address, dst, e.bytes);
        } else {
            long s = e.address, d = dst;
            int tail = stride - 12;
            for (int i = e.vertices; i > 0; i--, s += stride, d += stride) {
                MemoryUtil.memPutFloat(d, MemoryUtil.memGetFloat(s) + dx);
                MemoryUtil.memPutFloat(d + 4, MemoryUtil.memGetFloat(s + 4) + dy);
                MemoryUtil.memPutFloat(d + 8, MemoryUtil.memGetFloat(s + 8) + dz);
                MemoryUtil.memCopy(s + 12, d + 12, tail);
            }
        }
        ba.allotrope$setVertices(ba.allotrope$vertices() + e.vertices);
        ba.allotrope$setVertexPointer(dst + e.bytes - stride);
        ba.allotrope$setElementsToFill(0);
    }

    private static Entry find(Object quads, RenderType type, long hash, int[] k, int len) {
        Entry[] t = table;
        int mask = t.length - 1;
        for (int i = (int) hash & mask; ; i = (i + 1) & mask) {
            Entry e = t[i];
            if (e == null) return null;
            if (e.hash == hash && e.quads == quads && e.type == type && e.key.length == len
                    && Arrays.equals(e.key, 0, len, k, 0, len)) {
                return e;
            }
        }
    }

    private static void store(Object quads, RenderType type, long hash, int[] keyCopy, long srcAddr,
                              int vertices, int bytes, int stride, float etx, float ety, float etz) {
        if ((size + 1) * 4 >= table.length * 3) {
            Entry[] old = table;
            Entry[] next = new Entry[old.length << 1];
            int mask = next.length - 1;
            for (Entry e : old) {
                if (e != null) {
                    int i = (int) e.hash & mask;
                    while (next[i] != null) i = (i + 1) & mask;
                    next[i] = e;
                }
            }
            table = next;
        }
        Entry[] t = table;
        int mask = t.length - 1;
        int slot = (int) hash & mask;
        while (t[slot] != null) slot = (slot + 1) & mask;
        Entry e = new Entry();
        e.quads = quads;
        e.type = type;
        e.hash = hash;
        e.key = keyCopy;
        e.capacity = Math.max(bytes, 256);
        e.address = MemoryUtil.nmemAlloc(e.capacity);
        bytesCached += e.capacity;
        MemoryUtil.memCopy(srcAddr, e.address, bytes);
        e.vertices = vertices;
        e.bytes = bytes;
        e.stride = stride;
        e.tx = etx;
        e.ty = ety;
        e.tz = etz;
        e.lastUsed = frame;
        t[slot] = e;
        size++;
    }

    private static long buildKey(ItemFeatureRenderer.Submit submit) {
        int[] tints = submit.tintLayers();
        int tintLen = tints == null ? 0 : tints.length;
        int needed = 36 + tintLen;
        int[] k = key;
        if (k.length < needed) {
            k = key = new int[Integer.highestOneBit(needed) << 1];
        }
        PoseStack.Pose pose = submit.pose();
        Matrix4f m = pose.pose();
        Matrix3f nm = pose.normal();
        int n = 0;
        k[n++] = submit.lightCoords();
        k[n++] = submit.overlayCoords();
        k[n++] = submit.foilType().ordinal();
        k[n++] = ((PoseAccess) (Object) pose).allotrope$trustedNormals() ? 1 : 0;
        k[n++] = Float.floatToRawIntBits(m.m00());
        k[n++] = Float.floatToRawIntBits(m.m01());
        k[n++] = Float.floatToRawIntBits(m.m02());
        k[n++] = Float.floatToRawIntBits(m.m03());
        k[n++] = Float.floatToRawIntBits(m.m10());
        k[n++] = Float.floatToRawIntBits(m.m11());
        k[n++] = Float.floatToRawIntBits(m.m12());
        k[n++] = Float.floatToRawIntBits(m.m13());
        k[n++] = Float.floatToRawIntBits(m.m20());
        k[n++] = Float.floatToRawIntBits(m.m21());
        k[n++] = Float.floatToRawIntBits(m.m22());
        k[n++] = Float.floatToRawIntBits(m.m23());
        k[n++] = Float.floatToRawIntBits(m.m33());
        tx = m.m30();
        ty = m.m31();
        tz = m.m32();
        if (ModelCache.EXACT) {
            k[n++] = Float.floatToRawIntBits(tx);
            k[n++] = Float.floatToRawIntBits(ty);
            k[n++] = Float.floatToRawIntBits(tz);
        }
        k[n++] = Float.floatToRawIntBits(nm.m00());
        k[n++] = Float.floatToRawIntBits(nm.m01());
        k[n++] = Float.floatToRawIntBits(nm.m02());
        k[n++] = Float.floatToRawIntBits(nm.m10());
        k[n++] = Float.floatToRawIntBits(nm.m11());
        k[n++] = Float.floatToRawIntBits(nm.m12());
        k[n++] = Float.floatToRawIntBits(nm.m20());
        k[n++] = Float.floatToRawIntBits(nm.m21());
        k[n++] = Float.floatToRawIntBits(nm.m22());
        k[n++] = tintLen;
        for (int i = 0; i < tintLen; i++) {
            k[n++] = tints[i];
        }
        keyLen = n;
        long h0 = 0x9E3779B97F4A7C15L, h1 = 0xBF58476D1CE4E5B9L, h2 = 0x94D049BB133111EBL, h3 = 0x517CC1B727220A95L;
        int i = 0;
        for (; i + 3 < n; i += 4) {
            h0 = (h0 ^ k[i]) * 0x100000001B3L;
            h1 = (h1 ^ k[i + 1]) * 0x100000001B3L;
            h2 = (h2 ^ k[i + 2]) * 0x100000001B3L;
            h3 = (h3 ^ k[i + 3]) * 0x100000001B3L;
        }
        long h = (h0 ^ Long.rotateLeft(h1, 17)) ^ (Long.rotateLeft(h2, 33) ^ Long.rotateLeft(h3, 49));
        for (; i < n; i++) {
            h = (h ^ k[i]) * 0x100000001B3L;
        }
        return h ^ (h >>> 32);
    }
}
