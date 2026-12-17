package dev.allotrope.render.instances;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.allotrope.Allotrope;
import dev.allotrope.mixin.model_cache.BufferBuilderAccess;
import dev.allotrope.mixin.model_cache.ByteBufferBuilderAccess;
import dev.allotrope.mixin.model_cache.PoseAccess;
import dev.allotrope.render.ModelCache;
import java.util.Arrays;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryUtil;

/**
 * Memoizes the compact 160-byte/cuboid GPU instance stream emitted by {@link CubeModel}.
 *
 * <p>Same admission/eviction policy as {@link ModelCache} (keys seen in two consecutive frames; freed after 2 s
 * unused), with camera-relative translation factored out so idle mobs keep hitting while the camera moves. Replaying
 * an instanced model copies 5.4x fewer bytes and shifts 3x fewer floats than replaying expanded vertices.
 */
public final class CubeCache {
    public static boolean enabled = true;
    private static final boolean CACHE_ON = !Boolean.getBoolean("allotrope.cube_cache.off");
    private static final boolean STATS = Boolean.getBoolean("allotrope.cube_instances.stats")
            || Boolean.getBoolean("allotrope.model_cache.stats");

    private static final int STRIDE = InstanceLimits.STRIDE;
    private static final int MAX_ENTRIES = 16_384;
    private static final long MAX_BYTES = 32L * 1024 * 1024;
    private static final int EVICT_FRAMES = 120;
    private static final int SEEN_MASK = (1 << 15) - 1;

    private static Entry[] table = new Entry[1024];
    private static int size;
    private static long bytesCached;
    private static long frame = 1;
    private static int[] key = new int[512];
    private static int keyLen;
    private static float tx, ty, tz;
    private static final long[] seenPrev = new long[SEEN_MASK + 1];
    private static final long[] seenCur = new long[SEEN_MASK + 1];

    public static long hits, misses, stores;

    private static final class Entry {
        Object owner;
        RenderType type;
        long hash;
        int[] key;
        long address;
        int capacity;
        int boxes;
        int bytes;
        float tx, ty, tz;
        long lastUsed;
    }

    private CubeCache() {
    }

    public static void endFrame() {
        if (!CACHE_ON) return;
        frame++;
        if ((frame & 63) == 0 && size > 0) {
            evict();
        }
        if (STATS && (frame & 255) == 0) {
            long total = hits + misses;
            Allotrope.LOG.info("[cube_cache] hits={} ({}%) misses={} stores={} entries={} KB={}",
                    hits, total == 0 ? 0 : (hits * 100 / total), misses, stores, size, bytesCached / 1024);
        }
    }

    private static void evict() {
        long cutoff = frame - EVICT_FRAMES;
        Entry[] t = table;
        for (int i = 0; i < t.length; i++) {
            Entry e = t[i];
            if (e != null && e.lastUsed < cutoff) {
                free(e);
                t[i] = null;
                size--;
                rehashCluster(t, i);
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

    private static void free(Entry e) {
        if (e.address != 0) {
            MemoryUtil.nmemFree(e.address);
            bytesCached -= e.capacity;
            e.address = 0;
            e.capacity = 0;
        }
    }

    static int emitOrReplay(
            Model<?> rawModel,
            CubeModel model,
            RenderType type,
            BufferBuilderAccess builder,
            PoseStack stack,
            int tint,
            int overlay,
            int light
    ) {
        if (!enabled || !CACHE_ON || model.flatParts == null) {
            return model.emit(builder, stack, tint, overlay, light);
        }
        PoseStack.Pose rootPose = stack.last();
        long hash = buildKey(model.flatParts, rootPose, light, overlay, tint);
        hash = hash * 31 + System.identityHashCode(rawModel);
        hash = hash * 31 + System.identityHashCode(type);
        float mx = tx, my = ty, mz = tz;

        Entry hit = find(rawModel, type, hash, key, keyLen);
        if (hit != null) {
            hit.lastUsed = frame;
            if (STATS) hits++;
            return replay(builder, hit, mx, my, mz);
        }
        if (STATS) misses++;

        int slot = (int) (hash ^ (hash >>> 32)) & SEEN_MASK;
        long tag = (hash == 0 ? 1L : hash);
        boolean seenBefore = seenPrev[slot] == tag || seenCur[slot] == tag;
        seenPrev[slot] = seenCur[slot];
        seenCur[slot] = tag;

        var buffer = builder.allotrope$buffer();
        var storage = (ByteBufferBuilderAccess) buffer;
        long startOffset = storage.allotrope$writeOffset();
        int n = model.emit(builder, stack, tint, overlay, light);

        if (seenBefore && n > 0) {
            int bytes = n * STRIDE;
            if (bytesCached + bytes <= MAX_BYTES && size < MAX_ENTRIES) {
                store(rawModel, type, hash, Arrays.copyOf(key, keyLen), storage.allotrope$pointer() + startOffset, n, bytes, mx, my, mz);
                if (STATS) stores++;
            }
        }
        return n;
    }

    private static int replay(BufferBuilderAccess builder, Entry e, float ntx, float nty, float ntz) {
        var buffer = builder.allotrope$buffer();
        var storage = (ByteBufferBuilderAccess) buffer;
        long start = storage.allotrope$writeOffset();
        if (start < 0 || storage.allotrope$pointer() == 0 || start > Integer.MAX_VALUE - e.bytes) {
            throw new IllegalStateException("Invalid instance replay offset");
        }
        long dst = buffer.reserve(e.bytes);
        if (dst == 0 || dst != storage.allotrope$pointer() + start) {
            throw new IllegalStateException("Invalid instance replay reservation");
        }
        float dx = ntx - e.tx, dy = nty - e.ty, dz = ntz - e.tz;
        if (ModelCache.EXACT || (dx == 0.0F && dy == 0.0F && dz == 0.0F)) {
            MemoryUtil.memCopy(e.address, dst, e.bytes);
        } else {
            long s = e.address, d = dst;
            for (int b = e.boxes; b > 0; b--, s += STRIDE, d += STRIDE) {
                // Only P0 (12 bytes) depends on translation; EX, EY, EZ and tail (100 bytes) are translation-invariant!
                MemoryUtil.memPutFloat(d, MemoryUtil.memGetFloat(s) + dx);
                MemoryUtil.memPutFloat(d + 4, MemoryUtil.memGetFloat(s + 4) + dy);
                MemoryUtil.memPutFloat(d + 8, MemoryUtil.memGetFloat(s + 8) + dz);
                MemoryUtil.memPutInt(d + 12, MemoryUtil.memGetInt(s + 12));
                MemoryUtil.memPutLong(d + 16, MemoryUtil.memGetLong(s + 16));
                MemoryUtil.memPutLong(d + 24, MemoryUtil.memGetLong(s + 24));
                MemoryUtil.memPutLong(d + 32, MemoryUtil.memGetLong(s + 32));
                MemoryUtil.memPutLong(d + 40, MemoryUtil.memGetLong(s + 40));
                MemoryUtil.memPutLong(d + 48, MemoryUtil.memGetLong(s + 48));
                MemoryUtil.memPutLong(d + 56, MemoryUtil.memGetLong(s + 56));
                MemoryUtil.memPutLong(d + 64, MemoryUtil.memGetLong(s + 64));
                MemoryUtil.memPutLong(d + 72, MemoryUtil.memGetLong(s + 72));
                MemoryUtil.memPutLong(d + 80, MemoryUtil.memGetLong(s + 80));
                MemoryUtil.memPutLong(d + 88, MemoryUtil.memGetLong(s + 88));
                MemoryUtil.memPutLong(d + 96, MemoryUtil.memGetLong(s + 96));
                MemoryUtil.memPutLong(d + 104, MemoryUtil.memGetLong(s + 104));
            }
        }
        builder.allotrope$setVertices(builder.allotrope$vertices() + e.boxes);
        builder.allotrope$setVertexPointer(dst + e.bytes - STRIDE);
        if (CubeModel.STATS) {
            CubeModel.models++;
            CubeModel.boxes += e.boxes;
        }
        return e.boxes;
    }

    private static Entry find(Object owner, RenderType type, long hash, int[] k, int len) {
        Entry[] t = table;
        int mask = t.length - 1;
        for (int i = (int) hash & mask; ; i = (i + 1) & mask) {
            Entry e = t[i];
            if (e == null) return null;
            if (e.hash == hash && e.owner == owner && e.type == type && e.key.length == len
                    && Arrays.equals(e.key, 0, len, k, 0, len)) {
                return e;
            }
        }
    }

    private static void store(Object owner, RenderType type, long hash, int[] keyCopy, long srcAddr,
                              int boxes, int bytes, float etx, float ety, float etz) {
        if ((size + 1) * 4 >= table.length * 3) {
            grow();
        }
        Entry[] t = table;
        int mask = t.length - 1;
        int slot = (int) hash & mask;
        while (t[slot] != null) {
            slot = (slot + 1) & mask;
        }
        Entry e = new Entry();
        e.owner = owner;
        e.type = type;
        e.hash = hash;
        e.key = keyCopy;
        e.capacity = Math.max(bytes, 320);
        e.address = MemoryUtil.nmemAlloc(e.capacity);
        bytesCached += e.capacity;
        MemoryUtil.memCopy(srcAddr, e.address, bytes);
        e.boxes = boxes;
        e.bytes = bytes;
        e.tx = etx;
        e.ty = ety;
        e.tz = etz;
        e.lastUsed = frame;
        t[slot] = e;
        size++;
    }

    private static void grow() {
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

    private static long buildKey(ModelPart[] parts, PoseStack.Pose pose, int light, int overlay, int color) {
        int needed = 32 + parts.length * 10;
        int[] k = key;
        if (k.length < needed) {
            k = key = new int[Integer.highestOneBit(needed) << 1];
        }
        Matrix4f m = pose.pose();
        Matrix3f nm = pose.normal();
        int n = 0;
        k[n++] = light;
        k[n++] = overlay;
        k[n++] = color;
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
        for (ModelPart p : parts) {
            if (!p.visible) {
                k[n++] = 0;
                continue;
            }
            float x = p.x, y = p.y, z = p.z;
            float xr = p.xRot, yr = p.yRot, zr = p.zRot;
            float xs = p.xScale, ys = p.yScale, zs = p.zScale;
            int flags = 1 | (p.skipDraw ? 2 : 0);
            boolean hasPos = x != 0.0F || y != 0.0F || z != 0.0F;
            boolean hasRot = xr != 0.0F || yr != 0.0F || zr != 0.0F;
            boolean hasScale = xs != 1.0F || ys != 1.0F || zs != 1.0F;
            if (hasPos) flags |= 4;
            if (hasRot) flags |= 8;
            if (hasScale) flags |= 16;
            k[n++] = flags;
            if (hasPos) {
                k[n++] = Float.floatToRawIntBits(x);
                k[n++] = Float.floatToRawIntBits(y);
                k[n++] = Float.floatToRawIntBits(z);
            }
            if (hasRot) {
                k[n++] = Float.floatToRawIntBits(xr);
                k[n++] = Float.floatToRawIntBits(yr);
                k[n++] = Float.floatToRawIntBits(zr);
            }
            if (hasScale) {
                k[n++] = Float.floatToRawIntBits(xs);
                k[n++] = Float.floatToRawIntBits(ys);
                k[n++] = Float.floatToRawIntBits(zs);
            }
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
