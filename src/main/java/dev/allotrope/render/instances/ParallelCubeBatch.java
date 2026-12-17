package dev.allotrope.render.instances;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.allotrope.Allotrope;
import dev.allotrope.mixin.model_cache.PoseAccess;
import dev.allotrope.render.ModelCache;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.feature.RenderTypeFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.lwjgl.system.MemoryUtil;

/**
 * Parallel per-{@link Model} cuboid instance preparation for large entity groups.
 *
 * <p>Because Minecraft shares one {@link Model} instance per species (e.g. {@code CowModel}, {@code SheepModel},
 * {@code PigModel}, {@code ChickenModel}, {@code VillagerModel}), bucketing submits by {@link Model} identity
 * guarantees that no two worker threads ever mutate the same {@link Model} or {@link ModelPart}. Each lane owns
 * isolated matrix stacks, an isolated off-heap {@link LaneCache} shard, and a reusable native scratch buffer; the
 * render thread runs lane 0 itself while dedicated pre-warmed worker threads process lanes 1..W-1 concurrently,
 * then copies all results into {@link CubeBatch} in exact original submit order (0-diff visual parity).
 */
public final class ParallelCubeBatch {
    public static final boolean ENABLED = !Boolean.getBoolean("allotrope.parallel_cubes.off");
    private static final int MIN_SUBMITS = 48;
    private static final int STRIDE = InstanceLimits.STRIDE;
    private static final int NUM_WORKERS = Math.clamp(Runtime.getRuntime().availableProcessors() / 3, 2, 6);
    private static final int MAX_LANES = NUM_WORKERS + 1;

    private static final Lane[] LANES = new Lane[MAX_LANES];
    private static final Thread[] WORKERS = new Thread[NUM_WORKERS];
    private static final AtomicInteger GENERATION = new AtomicInteger(0);
    private static final AtomicInteger COMPLETED_BUCKETS = new AtomicInteger(0);
    private static final AtomicInteger NEXT_BUCKET = new AtomicInteger(0);
    private static volatile int activeBucketCount;
    private static volatile List<ModelFeatureRenderer.Submit<?>> currentSubmits;
    private static volatile boolean poolStarted;
    private static volatile long frameCounter = 1;

    // Render-thread reusable scratch arrays (zero allocation on steady-state frames)
    private static final IdentityHashMap<Model<?>, Bucket> BUCKET_MAP = new IdentityHashMap<>(32);
    private static final List<Bucket> ACTIVE_BUCKETS = new ArrayList<>(32);
    private static CubePipeline[] cachedPipelines = new CubePipeline[256];
    private static CubeModel[] cachedModels = new CubeModel[256];
    private static int[] outLane = new int[256];
    private static int[] outOffset = new int[256];
    private static int[] outBoxes = new int[256];

    static {
        for (int i = 0; i < MAX_LANES; i++) {
            LANES[i] = new Lane(i);
        }
    }

    private ParallelCubeBatch() {
    }

    public static void endFrame() {
        frameCounter++;
    }

    public static void clearCaches() {
        for (Bucket b : BUCKET_MAP.values()) {
            b.cache.clear();
        }
        BUCKET_MAP.clear();
        ACTIVE_BUCKETS.clear();
    }

    private static void ensurePool() {
        if (poolStarted) return;
        synchronized (ParallelCubeBatch.class) {
            if (poolStarted) return;
            for (int w = 0; w < NUM_WORKERS; w++) {
                final Lane lane = LANES[w + 1];
                Thread t = new Thread(() -> workerLoop(lane), "Allotrope-CubeWorker-" + w);
                t.setDaemon(true);
                t.setPriority(Thread.NORM_PRIORITY);
                t.start();
                WORKERS[w] = t;
            }
            poolStarted = true;
        }
    }

    private static void workerLoop(Lane lane) {
        int seenGen = 0;
        while (true) {
            int g = GENERATION.get();
            if ((g & 1) == 0 || g == seenGen) {
                int spins = 0;
                while (((g = GENERATION.get()) & 1) == 0 || g == seenGen) {
                    if (spins < 600) {
                        Thread.onSpinWait();
                        spins++;
                    } else {
                        LockSupport.park();
                        spins = 0;
                    }
                }
            }
            seenGen = g;
            if (lane.active) {
                lane.run(frameCounter, g);
            }
        }
    }

    /**
     * Attempts parallel preparation for {@code submits}. Returns {@code true} if handled (including fallback submits
     * via {@code fallback}), or {@code false} if single-threaded execution should run instead.
     */
    @SuppressWarnings("unchecked")
    public static boolean prepareGroup(
            RenderTypeFeatureRenderer.Group group,
            List<ModelFeatureRenderer.Submit<?>> submits,
            FallbackRunner fallback
    ) {
        if (!ENABLED || !CubeModel.enabled || !group.canReorder || ParallelEntityPipeline.shouldSkipParallelCubeBatch()) {
            return false;
        }
        int n = submits.size();
        if (n < MIN_SUBMITS) {
            return false;
        }
        ensureCapacity(n);

        for (int i = 0, m = ACTIVE_BUCKETS.size(); i < m; i++) {
            ACTIVE_BUCKETS.get(i).count = 0;
        }
        ACTIVE_BUCKETS.clear();
        int eligible = 0;

        for (int i = 0; i < n; i++) {
            ModelFeatureRenderer.Submit<?> s = submits.get(i);
            outBoxes[i] = -1;
            if (!(s.state() instanceof LivingEntityRenderState)
                    || s.uvMapping() != null || s.sheetedDecalPose() != null) {
                continue;
            }
            RenderType type = s.renderType();
            CubePipeline pipeline = CubePipeline.forPipeline(type.nonOitPipeline);
            if (pipeline == null || type.sortOnUpload()) {
                continue;
            }
            Model<?> rawModel = s.model();
            CubeModel cm = ((CubeModel.Holder) rawModel).allotrope$boxes();
            if (cm == CubeModel.UNSUPPORTED) {
                continue;
            }
            cachedPipelines[i] = pipeline;
            cachedModels[i] = cm;
            Bucket b = BUCKET_MAP.get(rawModel);
            if (b == null) {
                b = new Bucket(cm.maxBoxes());
                BUCKET_MAP.put(rawModel, b);
            }
            if (b.count == 0) {
                b.boxesPerModel = Math.max(1, cm.maxBoxes());
                ACTIVE_BUCKETS.add(b);
            }
            b.add(i);
            eligible++;
        }

        int numBuckets = ACTIVE_BUCKETS.size();
        if (eligible < MIN_SUBMITS || numBuckets < 2) {
            return false;
        }

        ensurePool();

        // Sort active buckets descending by estimated cuboid work (insertion sort on small list, zero alloc)
        for (int i = 1; i < numBuckets; i++) {
            Bucket key = ACTIVE_BUCKETS.get(i);
            int keyWork = key.work();
            int j = i - 1;
            while (j >= 0 && ACTIVE_BUCKETS.get(j).work() < keyWork) {
                ACTIVE_BUCKETS.set(j + 1, ACTIVE_BUCKETS.get(j));
                j--;
            }
            ACTIVE_BUCKETS.set(j + 1, key);
        }

        // Dynamic work-stealing with bucket-completion barrier (odd GENERATION = open, even = closed).
        // Render thread never waits for slow-to-wake workers once all buckets are completed.
        int activeLanes = Math.min(numBuckets, MAX_LANES);
        currentSubmits = submits;
        activeBucketCount = numBuckets;
        NEXT_BUCKET.set(0);
        COMPLETED_BUCKETS.set(0);
        for (int l = 0; l < MAX_LANES; l++) {
            LANES[l].reset();
        }

        int openGen = GENERATION.get() + 1; // guaranteed odd
        int workerTasks = activeLanes - 1;
        if (workerTasks > 0) {
            for (int l = 1; l < activeLanes; l++) {
                LANES[l].active = true;
            }
            GENERATION.set(openGen);
            for (int l = 1; l < activeLanes; l++) {
                LockSupport.unpark(WORKERS[l - 1]);
            }
        } else {
            GENERATION.set(openGen);
        }

        // Render thread executes lane 0 concurrently, pulling buckets until queue is empty
        LANES[0].run(frameCounter, openGen);

        // Wait ONLY for all buckets to complete (never for un-woken workers)
        while (COMPLETED_BUCKETS.get() < numBuckets) {
            Thread.onSpinWait();
        }
        GENERATION.set(openGen + 1); // even = closed; late-waking workers skip immediately

        // Assemble staged draws in exact original submit order (0-diff visual parity)
        CubeBatch batch = null;
        for (int i = 0; i < n; i++) {
            int boxes = outBoxes[i];
            if (boxes < 0) {
                batch = null;
                fallback.run(submits.get(i));
                continue;
            }
            if (boxes == 0) {
                continue;
            }
            ModelFeatureRenderer.Submit<?> s = submits.get(i);
            RenderType type = s.renderType();
            if (batch == null || !batch.acceptsBoxes(type, boxes)) {
                batch = new CubeBatch(group, type, cachedPipelines[i]);
            }
            Lane lane = LANES[outLane[i]];
            batch.appendPrecomputed(lane.bufPtr + outOffset[i], boxes);
        }
        return true;
    }

    private static void ensureCapacity(int n) {
        if (outBoxes.length < n) {
            int cap = Math.max(n, outBoxes.length << 1);
            cachedPipelines = new CubePipeline[cap];
            cachedModels = new CubeModel[cap];
            outLane = new int[cap];
            outOffset = new int[cap];
            outBoxes = new int[cap];
        }
    }

    @FunctionalInterface
    public interface FallbackRunner {
        void run(ModelFeatureRenderer.Submit<?> submit);
    }

    private static final class Bucket {
        final LaneCache cache = new LaneCache();
        int[] indices = new int[32];
        int count;
        int boxesPerModel;

        Bucket(int boxesPerModel) {
            this.boxesPerModel = Math.max(1, boxesPerModel);
        }

        void add(int idx) {
            if (count == indices.length) {
                indices = Arrays.copyOf(indices, indices.length << 1);
            }
            indices[count++] = idx;
        }

        int work() {
            return count * boxesPerModel;
        }
    }

    private static final class Lane {
        final int id;
        final Matrix4f[] m4 = new Matrix4f[CubeModel.MAX_DEPTH];
        final Matrix3f[] m3 = new Matrix3f[CubeModel.MAX_DEPTH];
        final Quaternionf quat = new Quaternionf();
        long bufPtr;
        int bufCap;
        int bufPos;
        volatile boolean active;

        Lane(int id) {
            this.id = id;
            for (int i = 0; i < CubeModel.MAX_DEPTH; i++) {
                m4[i] = new Matrix4f();
                m3[i] = new Matrix3f();
            }
        }

        void reset() {
            this.bufPos = 0;
            this.active = false;
        }

        void ensureBuffer(int neededBytes) {
            if (bufCap >= neededBytes) return;
            int nextCap = Math.max(neededBytes, Math.max(65536, bufCap << 1));
            long nextPtr = MemoryUtil.nmemAlloc(nextCap);
            if (bufPtr != 0) {
                if (bufPos > 0) {
                    MemoryUtil.memCopy(bufPtr, nextPtr, bufPos);
                }
                MemoryUtil.nmemFree(bufPtr);
            }
            bufPtr = nextPtr;
            bufCap = nextCap;
        }

        @SuppressWarnings("unchecked")
        void run(long frame, int expectedGen) {
            List<ModelFeatureRenderer.Submit<?>> list = currentSubmits;
            int totalBuckets = activeBucketCount;
            while (GENERATION.get() == expectedGen) {
                int bi = NEXT_BUCKET.getAndIncrement();
                if (bi >= totalBuckets) {
                    break;
                }
                Bucket b = ACTIVE_BUCKETS.get(bi);
                LaneCache cache = b.cache;
                cache.beginFrame(frame);
                int estimatedBytes = bufPos + (b.work() + 32) * STRIDE;
                ensureBuffer(estimatedBytes);
                int[] indices = b.indices;
                int count = b.count;
                for (int j = 0; j < count; j++) {
                    int idx = indices[j];
                    ModelFeatureRenderer.Submit<Object> s = (ModelFeatureRenderer.Submit<Object>) list.get(idx);
                    CubeModel cm = cachedModels[idx];
                    int maxBytes = cm.maxBoxes() * STRIDE;
                    if (bufPos + maxBytes > bufCap) {
                        ensureBuffer(bufPos + maxBytes);
                    }
                    try {
                        s.model().setupAnim(s.state());
                        int n = cache.emitOrReplay(
                                s.model(), cm, s.renderType(), s.pose(),
                                s.tintedColor(), s.overlayCoords(), s.lightCoords(),
                                bufPtr + bufPos, bufPtr + bufCap, m4, m3, quat);
                        outLane[idx] = id;
                        outOffset[idx] = bufPos;
                        outBoxes[idx] = n;
                        bufPos += n * STRIDE;
                    } catch (Throwable t) {
                        Allotrope.LOG.debug("[parallel_cubes] fallback on {}", s.model().getClass().getSimpleName(), t);
                        outBoxes[idx] = -1;
                    }
                }
                COMPLETED_BUCKETS.incrementAndGet();
            }
        }
    }

    /** Per-lane isolated off-heap instance cache (same policy as CubeCache, zero cross-thread sharing). */
    private static final class LaneCache {
        private static final boolean CACHE_ON = !Boolean.getBoolean("allotrope.cube_cache.off");
        private static final int MAX_ENTRIES = 8192;
        private static final long MAX_BYTES = 16L * 1024 * 1024;
        private static final int EVICT_FRAMES = 120;
        private static final int SEEN_MASK = (1 << 14) - 1;

        private Entry[] table = new Entry[512];
        private int size;
        private long bytesCached;
        private long frame = 1;
        private long lastEvictFrame;
        private int[] key = new int[512];
        private int keyLen;
        private float tx, ty, tz;
        private final long[] seenPrev = new long[SEEN_MASK + 1];
        private final long[] seenCur = new long[SEEN_MASK + 1];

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

        void clear() {
            Entry[] t = table;
            for (int i = 0; i < t.length; i++) {
                Entry e = t[i];
                if (e != null) {
                    if (e.address != 0) {
                        MemoryUtil.nmemFree(e.address);
                        e.address = 0;
                    }
                    t[i] = null;
                }
            }
            size = 0;
            bytesCached = 0;
        }

        void beginFrame(long f) {
            this.frame = f;
            if (CACHE_ON && size > 0 && (f - lastEvictFrame) >= 64) {
                lastEvictFrame = f;
                long cutoff = f - EVICT_FRAMES;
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

        int emitOrReplay(
                Model<?> rawModel, CubeModel model, RenderType type, PoseStack.Pose rootPose,
                int tint, int overlay, int light,
                long dst, long limit, Matrix4f[] m4, Matrix3f[] m3, Quaternionf quat
        ) {
            if (!CubeCache.enabled || !CACHE_ON || model.flatParts == null) {
                return model.emitToAddress(dst, limit, rootPose, tint, overlay, light, m4, m3, quat);
            }
            long hash = buildKey(model.flatParts, rootPose, light, overlay, tint);
            hash = hash * 31 + System.identityHashCode(rawModel);
            hash = hash * 31 + System.identityHashCode(type);
            float mx = tx, my = ty, mz = tz;

            Entry hit = find(rawModel, type, hash, key, keyLen);
            if (hit != null) {
                hit.lastUsed = frame;
                replay(dst, hit, mx, my, mz);
                return hit.boxes;
            }

            int slot = (int) (hash ^ (hash >>> 32)) & SEEN_MASK;
            long tag = (hash == 0 ? 1L : hash);
            boolean seenBefore = seenPrev[slot] == tag || seenCur[slot] == tag;
            seenPrev[slot] = seenCur[slot];
            seenCur[slot] = tag;

            int n = model.emitToAddress(dst, limit, rootPose, tint, overlay, light, m4, m3, quat);
            if (seenBefore && n > 0) {
                int bytes = n * STRIDE;
                if (bytesCached + bytes <= MAX_BYTES && size < MAX_ENTRIES) {
                    store(rawModel, type, hash, Arrays.copyOf(key, keyLen), dst, n, bytes, mx, my, mz);
                }
            }
            return n;
        }

        private static void replay(long dst, Entry e, float ntx, float nty, float ntz) {
            float dx = ntx - e.tx, dy = nty - e.ty, dz = ntz - e.tz;
            if (ModelCache.EXACT || (dx == 0.0F && dy == 0.0F && dz == 0.0F)) {
                MemoryUtil.memCopy(e.address, dst, e.bytes);
            } else {
                long s = e.address, d = dst;
                for (int b = e.boxes; b > 0; b--, s += STRIDE, d += STRIDE) {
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
        }

        private Entry find(Object owner, RenderType type, long hash, int[] k, int len) {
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

        private void store(Object owner, RenderType type, long hash, int[] keyCopy, long srcAddr,
                           int boxes, int bytes, float etx, float ety, float etz) {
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
            e.owner = owner;
            e.type = type;
            e.hash = hash;
            e.key = keyCopy;
            e.capacity = Math.max(bytes, 224);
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

        private long buildKey(ModelPart[] parts, PoseStack.Pose pose, int light, int overlay, int color) {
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
}
