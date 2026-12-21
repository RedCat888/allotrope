package dev.allotrope.render;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.allotrope.Allotrope;
import dev.allotrope.AllotropeConfig;
import dev.allotrope.mixin.model_cache.BufferBuilderAccess;
import dev.allotrope.mixin.model_cache.ByteBufferBuilderAccess;
import dev.allotrope.mixin.model_cache.PoseAccess;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.List;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.SpriteCoordinateExpander;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryUtil;

/**
 * Model output memoization: replays the vertex bytes of entity models (and of individual model parts) whose inputs did
 * not change.
 *
 * <p>Every frame, every visible entity model is rebuilt from scratch: the part tree is walked, each part's transform
 * is composed, and each cuboid's 24 vertices are transformed and written. That is the largest cost on the render
 * thread in entity-heavy scenes, yet most of that geometry is identical frame after frame.
 *
 * <p>Two levels share one mechanism:
 * <ul>
 * <li><b>Whole model.</b> {@code Model.renderToBuffer} is final and a pure function of: the model, the pose (linear
 * part, normal matrix, trusted-normals flag, translation), every part's transform/visibility after {@code setupAnim},
 * light, overlay, tint, and the vertex format. An exact key match replays the whole model with one copy.</li>
 * <li><b>Per part (opt-in, see {@link #PARTS}).</b> When the whole model misses (an animated mob: legs swing, head turns), each part's own emission
 * is a pure function of its composed pose and light/overlay/tint. The part key omits the translation, so unchanged
 * parts (bodies, heads, horns) keep hitting while the mob walks, and identical parts of different mobs facing the same
 * way share an entry.</li>
 * </ul>
 * Translations are factored out of both keys so the cache keeps hitting while the camera and entities move (poses are
 * camera relative); the delta is added to each replayed position. That re-association is the only numerical difference
 * from vanilla: positions can differ by about one float ulp. {@code -Dallotrope.model_cache.exact=true} keys on the
 * translation too, which is bit-exact. Entries are stored only when the same key was also seen in the previous frame,
 * so continuously changing inputs cost one hash and never allocate. Entries unused for 2 s are freed.
 */
public final class ModelCache {
    public interface PartsHolder {
        ModelPart[] allotrope$parts();
    }

    public static final boolean EXACT = Boolean.getBoolean("allotrope.model_cache.exact");
    public static final boolean STATS = Boolean.getBoolean("allotrope.model_cache.stats");
    /** Debug: on a part hit, emit fresh instead and compare against the cached bytes (logs mismatches). */
    private static final boolean VERIFY = Boolean.getBoolean("allotrope.model_cache.verify");
    private static int verifyLogged;
    /**
     * Per-part level, opt-in ({@code -Dallotrope.model_cache.parts=true}). Verified bit-exact (exact mode, 25M part
     * replays) but measured net-negative: mobs rd16 stack+allotrope 313/312 FPS with it vs 353/359 without, vanilla path
     * 293/288 vs 308/308. Hashing ~25 key ints per part costs more than emitting a few cuboids, especially with Sodium.
     */
    public static final boolean PARTS = AllotropeConfig.enabled("model_cache") && Boolean.getBoolean("allotrope.model_cache.parts");
    /** Whole-model level; {@code -Dallotrope.model_cache.models=false} leaves only the per-part level (parity testing). */
    private static final boolean MODELS_ON = !"false".equals(System.getProperty("allotrope.model_cache.models"));
    private static final int EVICT_FRAMES = 240 * 2;
    private static final int MAX_BYTES = 1 << 20;

    public static RenderType renderType;
    /** Runtime switch (bench A/B within one run). */
    public static boolean enabled = true;
    public static long hits, misses, stores, bypass, partHits, partMisses, partStores;

    private static Thread renderThread;
    private static int frame;
    private static final Level MODELS = new Level();
    private static final Level PARTS_LEVEL = new Level();
    private static int[] key = new int[256];
    private static int keyLen;
    private static final int[] PKEY = new int[48];
    private static float tx, ty, tz;
    private static long bytesCached;
    /** Set by {@link #unwrap}: the atlas sprite of a UV-remapping wrapper, or null. */
    private static TextureAtlasSprite unwrappedSprite;

    private static final class Level {
        final Long2ObjectOpenHashMap<Entry> cache = new Long2ObjectOpenHashMap<>();
        LongOpenHashSet seenPrev = new LongOpenHashSet(), seenCur = new LongOpenHashSet();

        void swap() {
            LongOpenHashSet t = seenPrev;
            seenPrev = seenCur;
            seenCur = t;
            seenCur.clear();
        }
    }

    private static final class Entry {
        Object owner;
        RenderType type;
        Object sprite;
        VertexFormat format;
        int[] key;
        long address;
        int capacity, bytes, vertices;
        float tx, ty, tz;
        int lastUsed;
    }

    private static final ArrayDeque<Entry> POOL = new ArrayDeque<>();
    private static final java.util.HashMap<String, Long> BYPASS = new java.util.HashMap<>();

    private ModelCache() {
    }

    /** Called once per level frame. */
    public static void endFrame() {
        frame++;
        MODELS.swap();
        if (PARTS) {
            PARTS_LEVEL.swap();
        }
        if ((frame & 255) == 0) {
            if (MODELS.cache.size() > 64) {
                evict(MODELS.cache);
            }
            if (PARTS && PARTS_LEVEL.cache.size() > 64) {
                evict(PARTS_LEVEL.cache);
            }
        }
        if (STATS && (frame % 2400) == 0) {
            Allotrope.LOG.info("[model_cache] hits={} misses={} stores={} bypass={} | parts hits={} misses={} stores={} | entries={}+{} {} KB",
                    hits, misses, stores, bypass, partHits, partMisses, partStores, MODELS.cache.size(), PARTS_LEVEL.cache.size(),
                    bytesCached >> 10);
            BYPASS.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue(), a.getValue())).limit(8)
                    .forEach(en -> Allotrope.LOG.info("[model_cache] bypass {} x{}", en.getKey().replaceAll("RenderSetup\\[.*?textures=", "tex="), en.getValue()));
        }
    }

    private static void evict(Long2ObjectOpenHashMap<Entry> cache) {
        ObjectIterator<Long2ObjectOpenHashMap.Entry<Entry>> it = cache.long2ObjectEntrySet().fastIterator();
        while (it.hasNext()) {
            Entry e = it.next().getValue();
            if (frame - e.lastUsed > EVICT_FRAMES) {
                it.remove();
                release(e);
            }
        }
    }

    private static void release(Entry e) {
        bytesCached -= e.capacity;
        e.owner = null;
        e.type = null;
        e.sprite = null;
        if (POOL.size() < 256) {
            POOL.push(e);
        } else {
            MemoryUtil.nmemFree(e.address);
            e.address = 0;
        }
    }

    /**
     * Block entities (chests, banners, ...) write through an atlas-sprite UV remapper; its output is a pure function of
     * the sprite's bounds, so the sprite joins the key and the inner builder is captured.
     */
    private static BufferBuilder unwrap(VertexConsumer buffer) {
        unwrappedSprite = null;
        if (buffer instanceof BufferBuilder b) {
            return b;
        }
        if (buffer instanceof SpriteCoordinateExpander sce && sce.delegate() instanceof BufferBuilder b
                && sce.mapping() instanceof TextureAtlasSprite s) {
            unwrappedSprite = s;
            return b;
        }
        return null;
    }

    private static boolean usable(BufferBuilder bb) {
        return enabled && bb != null && onRenderThread() && ((BufferBuilderAccess) bb).allotrope$format() == DefaultVertexFormat.ENTITY;
    }

    public static void render(Model<?> model, PoseStack poseStack, VertexConsumer buffer, int light, int overlay, int color) {
        BufferBuilder bb = unwrap(buffer);
        TextureAtlasSprite sprite = unwrappedSprite;
        if (!MODELS_ON || !(model instanceof PartsHolder holder) || !usable(bb)) {
            if (STATS) {
                bypass++;
                String why = bb == null ? "buffer:" + buffer.getClass().getSimpleName()
                        : !(model instanceof PartsHolder) ? "model" : "format/thread";
                BYPASS.merge(why + " " + renderType, 1L, Long::sum);
            }
            model.renderToBuffer(poseStack, buffer, light, overlay, color);
            return;
        }
        BufferBuilderAccess ba = (BufferBuilderAccess) bb;
        RenderType type = renderType;
        long hash = buildKey(holder.allotrope$parts(), poseStack.last(), light, overlay, color);
        int[] k = key;
        int n = keyLen;
        if (sprite != null) {
            n = putSprite(k, n, sprite);
            keyLen = n;
            hash = (hash ^ k[n - 4] ^ ((long) k[n - 2] << 32)) * 0x100000001B3L + System.identityHashCode(sprite);
        }
        hash = hash * 31 + System.identityHashCode(model);
        hash = hash * 31 + System.identityHashCode(type);
        // Locals: per-part replays inside renderToBuffer overwrite the shared translation scratch.
        float mx = tx, my = ty, mz = tz;
        Level lv = MODELS;
        Entry e = lv.cache.get(hash);
        if (e != null && e.owner == model && e.type == type && e.sprite == sprite && e.format == ba.allotrope$format()
                && e.key.length == n && Arrays.equals(e.key, 0, n, k, 0, n)) {
            if (replay(ba, e, mx, my, mz)) {
                e.lastUsed = frame;
                if (STATS) hits++;
                return;
            }
        }
        if (STATS) misses++;
        boolean store = (e == null || e.lastUsed != frame) && lv.seenPrev.contains(hash);
        lv.seenCur.add(hash);
        if (!store || ba.allotrope$elementsToFill() != 0) {
            model.renderToBuffer(poseStack, buffer, light, overlay, color);
            return;
        }
        ByteBufferBuilderAccess bufAccess = (ByteBufferBuilderAccess) ba.allotrope$buffer();
        long start = bufAccess.allotrope$writeOffset();
        int v0 = ba.allotrope$vertices();
        int[] keyCopy = Arrays.copyOf(k, n);
        model.renderToBuffer(poseStack, buffer, light, overlay, color);
        if (capture(lv, hash, e, model, type, sprite, keyCopy, mx, my, mz, ba, bufAccess, start, v0) && STATS) {
            stores++;
        }
    }

    /**
     * Per-part emission ({@code ModelPart.compile}): replays the part's cubes if its composed pose, light, overlay and
     * tint match a cached entry. Called from the part-render override in {@code model_iter.ModelPartMixin}.
     */
    public static void compilePart(ModelPart part, List<ModelPart.Cube> cubes, PoseStack.Pose pose, VertexConsumer buffer,
                                   int light, int overlay, int color) {
        BufferBuilder bb;
        if (!PARTS || !usable(bb = unwrap(buffer))) {
            emit(cubes, pose, buffer, light, overlay, color);
            return;
        }
        TextureAtlasSprite sprite = unwrappedSprite;
        BufferBuilderAccess ba = (BufferBuilderAccess) bb;
        int[] k = PKEY;
        int n = putPose(k, 0, pose, light, overlay, color);
        if (sprite != null) {
            n = putSprite(k, n, sprite);
        }
        float px = tx, py = ty, pz = tz;
        long hash = hash(k, n);
        hash = hash * 31 + System.identityHashCode(part);
        if (sprite != null) {
            hash = hash * 31 + System.identityHashCode(sprite);
        }
        Level lv = PARTS_LEVEL;
        Entry e = lv.cache.get(hash);
        if (e != null && e.owner == part && e.sprite == sprite && e.format == ba.allotrope$format()
                && e.key.length == n && Arrays.equals(e.key, 0, n, k, 0, n)) {
            if (VERIFY && ba.allotrope$elementsToFill() == 0) {
                verify(part, cubes, pose, buffer, light, overlay, color, ba, e, px, py, pz, sprite);
                return;
            }
            if (replay(ba, e, px, py, pz)) {
                e.lastUsed = frame;
                if (STATS) partHits++;
                return;
            }
        }
        if (STATS) partMisses++;
        boolean store = (e == null || e.lastUsed != frame) && lv.seenPrev.contains(hash);
        lv.seenCur.add(hash);
        if (!store || ba.allotrope$elementsToFill() != 0) {
            emit(cubes, pose, buffer, light, overlay, color);
            return;
        }
        ByteBufferBuilderAccess bufAccess = (ByteBufferBuilderAccess) ba.allotrope$buffer();
        long start = bufAccess.allotrope$writeOffset();
        int v0 = ba.allotrope$vertices();
        emit(cubes, pose, buffer, light, overlay, color);
        if (capture(lv, hash, e, part, null, sprite, Arrays.copyOf(k, n), px, py, pz, ba, bufAccess, start, v0) && STATS) {
            partStores++;
        }
    }

    private static void verify(ModelPart part, List<ModelPart.Cube> cubes, PoseStack.Pose pose, VertexConsumer buffer, int light,
                               int overlay, int color, BufferBuilderAccess ba, Entry e, float px, float py, float pz, Object sprite) {
        ByteBufferBuilderAccess bufAccess = (ByteBufferBuilderAccess) ba.allotrope$buffer();
        long start = bufAccess.allotrope$writeOffset();
        int v0 = ba.allotrope$vertices();
        emit(cubes, pose, buffer, light, overlay, color);
        long bytes = bufAccess.allotrope$writeOffset() - start;
        int count = ba.allotrope$vertices() - v0;
        long base = bufAccess.allotrope$pointer() + start;
        e.lastUsed = frame;
        if (bytes != e.bytes || count != e.vertices) {
            if (verifyLogged++ < 40) {
                Allotrope.LOG.warn("[model_cache.verify] size mismatch part={} cubes={} cached={}B/{}v fresh={}B/{}v sprite={}",
                        part, cubes.size(), e.bytes, e.vertices, bytes, count, sprite);
            }
            return;
        }
        int size = ba.allotrope$vertexSize();
        float dx = px - e.tx, dy = py - e.ty, dz = pz - e.tz;
        for (int off = 0; off < bytes; off += 4) {
            int fresh = MemoryUtil.memGetInt(base + off);
            int cached = MemoryUtil.memGetInt(e.address + off);
            int field = off % size;
            if (field < 12 && !EXACT) {
                float d = field == 0 ? dx : field == 4 ? dy : dz;
                cached = Float.floatToRawIntBits(Float.intBitsToFloat(cached) + d);
            }
            if (fresh != cached) {
                if (verifyLogged++ < 40) {
                    Allotrope.LOG.warn("[model_cache.verify] part={} cubes={} vtx={} field@{} fresh={} ({}) cached={} ({}) light={} overlay={} color={} sprite={} key={}",
                            Integer.toHexString(System.identityHashCode(part)), cubes.size(), off / size, field,
                            Integer.toHexString(fresh), Float.intBitsToFloat(fresh), Integer.toHexString(cached),
                            Float.intBitsToFloat(cached), light, overlay, Integer.toHexString(color), sprite, Arrays.toString(e.key));
                }
                return;
            }
        }
    }

    private static void emit(List<ModelPart.Cube> cubes, PoseStack.Pose pose, VertexConsumer buffer, int light, int overlay, int color) {
        for (int i = 0, s = cubes.size(); i < s; i++) {
            cubes.get(i).compile(pose, buffer, light, overlay, color);
        }
    }

    /** Copies the bytes written since {@code start} into an entry (new, or re-filled). */
    private static boolean capture(Level lv, long hash, Entry e, Object owner, RenderType type, Object sprite, int[] keyCopy,
                                   float etx, float ety, float etz, BufferBuilderAccess ba, ByteBufferBuilderAccess bufAccess,
                                   long start, int v0) {
        long end = bufAccess.allotrope$writeOffset();
        int count = ba.allotrope$vertices() - v0;
        int size = ba.allotrope$vertexSize();
        long bytes = end - start;
        if (ba.allotrope$elementsToFill() != 0 || bytes != (long) count * size || bytes <= 0 || bytes > MAX_BYTES) {
            return false; // incomplete vertex or unexpected layout: don't memoize
        }
        if (e == null) {
            e = POOL.isEmpty() ? new Entry() : POOL.pop();
            lv.cache.put(hash, e);
        } else {
            bytesCached -= e.capacity;
        }
        if (e.capacity < bytes) {
            if (e.address != 0) {
                MemoryUtil.nmemFree(e.address);
            }
            e.capacity = (int) Math.max(bytes, 256);
            e.address = MemoryUtil.nmemAlloc(e.capacity);
        }
        bytesCached += e.capacity;
        MemoryUtil.memCopy(bufAccess.allotrope$pointer() + start, e.address, bytes);
        e.owner = owner;
        e.type = type;
        e.sprite = sprite;
        e.format = ba.allotrope$format();
        e.key = keyCopy;
        e.bytes = (int) bytes;
        e.vertices = count;
        e.tx = etx;
        e.ty = ety;
        e.tz = etz;
        e.lastUsed = frame;
        return true;
    }

    private static boolean onRenderThread() {
        Thread t = Thread.currentThread();
        if (renderThread == null) {
            renderThread = t;
        }
        return t == renderThread;
    }

    /** Appends the cached vertices, shifting positions (float3 at offset 0) by the translation delta. */
    private static boolean replay(BufferBuilderAccess ba, Entry e, float ntx, float nty, float ntz) {
        if (ba.allotrope$elementsToFill() != 0 || !ba.allotrope$building()) {
            return false;
        }
        int size = ba.allotrope$vertexSize();
        long dst = ba.allotrope$buffer().reserve(e.bytes);
        float dx = ntx - e.tx, dy = nty - e.ty, dz = ntz - e.tz;
        if (EXACT || (dx == 0.0F && dy == 0.0F && dz == 0.0F)) {
            MemoryUtil.memCopy(e.address, dst, e.bytes);
        } else if (size == 36) {
            // Fused copy + translate: one pass over the source instead of a bulk copy followed by a read-modify-write.
            long s = e.address, d = dst;
            for (int i = e.vertices; i > 0; i--, s += 36, d += 36) {
                MemoryUtil.memPutFloat(d, MemoryUtil.memGetFloat(s) + dx);
                MemoryUtil.memPutFloat(d + 4, MemoryUtil.memGetFloat(s + 4) + dy);
                MemoryUtil.memPutFloat(d + 8, MemoryUtil.memGetFloat(s + 8) + dz);
                MemoryUtil.memPutLong(d + 12, MemoryUtil.memGetLong(s + 12));
                MemoryUtil.memPutLong(d + 20, MemoryUtil.memGetLong(s + 20));
                MemoryUtil.memPutLong(d + 28, MemoryUtil.memGetLong(s + 28));
            }
        } else {
            MemoryUtil.memCopy(e.address, dst, e.bytes);
            long p = dst;
            for (int i = 0; i < e.vertices; i++, p += size) {
                MemoryUtil.memPutFloat(p, MemoryUtil.memGetFloat(p) + dx);
                MemoryUtil.memPutFloat(p + 4, MemoryUtil.memGetFloat(p + 4) + dy);
                MemoryUtil.memPutFloat(p + 8, MemoryUtil.memGetFloat(p + 8) + dz);
            }
        }
        ba.allotrope$setVertices(ba.allotrope$vertices() + e.vertices);
        ba.allotrope$setVertexPointer(dst + e.bytes - size);
        ba.allotrope$setElementsToFill(0);
        return true;
    }

    private static int putSprite(int[] k, int n, TextureAtlasSprite sprite) {
        k[n++] = Float.floatToRawIntBits(sprite.getU0());
        k[n++] = Float.floatToRawIntBits(sprite.getU1());
        k[n++] = Float.floatToRawIntBits(sprite.getV0());
        k[n++] = Float.floatToRawIntBits(sprite.getV1());
        return n;
    }

    /** Light, overlay, tint, normals flag, the pose minus its translation (left in tx/ty/tz), and the normal matrix. */
    private static int putPose(int[] k, int n, PoseStack.Pose pose, int light, int overlay, int color) {
        Matrix4f m = pose.pose();
        Matrix3f nm = pose.normal();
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
        k[n++] = Float.floatToRawIntBits(nm.m00());
        k[n++] = Float.floatToRawIntBits(nm.m01());
        k[n++] = Float.floatToRawIntBits(nm.m02());
        k[n++] = Float.floatToRawIntBits(nm.m10());
        k[n++] = Float.floatToRawIntBits(nm.m11());
        k[n++] = Float.floatToRawIntBits(nm.m12());
        k[n++] = Float.floatToRawIntBits(nm.m20());
        k[n++] = Float.floatToRawIntBits(nm.m21());
        k[n++] = Float.floatToRawIntBits(nm.m22());
        tx = m.m30();
        ty = m.m31();
        tz = m.m32();
        if (EXACT) {
            k[n++] = Float.floatToRawIntBits(tx);
            k[n++] = Float.floatToRawIntBits(ty);
            k[n++] = Float.floatToRawIntBits(tz);
        }
        return n;
    }

    private static long buildKey(ModelPart[] parts, PoseStack.Pose pose, int light, int overlay, int color) {
        int need = 40 + parts.length * 10;
        if (key.length < need) {
            key = new int[need * 2];
        }
        int[] k = key;
        int n = putPose(k, 0, pose, light, overlay, color);
        for (ModelPart p : parts) {
            k[n++] = Float.floatToRawIntBits(p.x);
            k[n++] = Float.floatToRawIntBits(p.y);
            k[n++] = Float.floatToRawIntBits(p.z);
            k[n++] = Float.floatToRawIntBits(p.xRot);
            k[n++] = Float.floatToRawIntBits(p.yRot);
            k[n++] = Float.floatToRawIntBits(p.zRot);
            k[n++] = Float.floatToRawIntBits(p.xScale);
            k[n++] = Float.floatToRawIntBits(p.yScale);
            k[n++] = Float.floatToRawIntBits(p.zScale);
            k[n++] = (p.visible ? 1 : 0) | (p.skipDraw ? 2 : 0);
        }
        keyLen = n;
        return hash(k, n);
    }

    private static long hash(int[] k, int n) {
        // Four independent lanes: a single multiply chain is latency-bound (~5 cycles/int); lanes run in parallel.
        long h0 = 0x9E3779B97F4A7C15L, h1 = 0xC2B2AE3D27D4EB4FL, h2 = 0x165667B19E3779F9L, h3 = 0x27D4EB2F165667C5L;
        int i = 0;
        for (; i + 4 <= n; i += 4) {
            h0 = (h0 + k[i]) * 0x9E3779B97F4A7C15L;
            h1 = (h1 + k[i + 1]) * 0x9E3779B97F4A7C15L;
            h2 = (h2 + k[i + 2]) * 0x9E3779B97F4A7C15L;
            h3 = (h3 + k[i + 3]) * 0x9E3779B97F4A7C15L;
        }
        for (; i < n; i++) {
            h0 = (h0 + k[i]) * 0xC2B2AE3D27D4EB4FL;
        }
        long h = h0 ^ Long.rotateLeft(h1, 17) ^ Long.rotateLeft(h2, 31) ^ Long.rotateLeft(h3, 47) ^ n;
        h ^= h >>> 32;
        h *= 0xD6E8FEB86659FD93L;
        h ^= h >>> 32;
        return h;
    }
}
