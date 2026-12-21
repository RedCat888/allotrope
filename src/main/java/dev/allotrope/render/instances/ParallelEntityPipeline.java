package dev.allotrope.render.instances;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.allotrope.Allotrope;
import dev.allotrope.mixin.entity_extract.LivingEntityEquipmentAccessor;
import dev.allotrope.mixin.model_cache.PoseAccess;
import dev.allotrope.mixin.parallel_entities.LevelEntityGetterAdapterAccessor;
import dev.allotrope.render.ModelCache;
import dev.allotrope.util.EntityEquipmentAccess;
import dev.allotrope.util.EntityLightHolder;
import dev.allotrope.util.EntityLookupSnapshotAccess;
import dev.allotrope.util.EntityTypeDeferredAccess;
import dev.allotrope.util.LightEpoch;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.OrderedSubmitNodeCollector;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.block.MovingBlockRenderState;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.EntityRenderers;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.entity.state.HoldingEntityRenderState;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.feature.RenderTypeFeatureRenderer;
import net.minecraft.client.renderer.gizmos.DrawableGizmoPrimitives;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.client.renderer.state.level.QuadParticleRenderState;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.UvMapping;
import net.minecraft.client.resources.model.geometry.ItemQuads;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraft.world.TickRateManager;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Leashable;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.entity.LevelEntityGetter;
import net.minecraft.world.level.entity.LevelEntityGetterAdapter;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.lwjgl.system.MemoryUtil;

/**
 * Parallel Entity Pipeline (PEP):
 *
 * <p>Uses per-worker {@link EntityRenderer} replicas (created via {@link EntityRenderers#createEntityRenderers}
 * on resource reload) so every worker thread owns isolated {@code EntityRenderer}, {@code Model}, {@code ModelPart},
 * {@code PoseStack}, and cuboid instance cache state.
 *
 * <p>Stage 1 ({@link #extractVisibleEntities}) runs entity visibility tests and {@code createRenderState} in parallel
 * chunks (deferring cold intra-tick light misses and ineligible entities to the render thread for zero locking and
 * zero {@code DataLayerStorageMap} races).
 *
 * <p>Stage 2 ({@link #submitEntities}) runs {@code renderer.submit} AND single-pass 112-byte cuboid instance emission
 * together on workers, then replays {@link PrecomputedModelToken} entries in exact original entity order so
 * {@code ModelFeatureRenderer} only performs a contiguous {@code memCopy} into {@code StagedVertexBuffer} (0-diff
 * exact visual parity).
 */
public final class ParallelEntityPipeline {
    public static boolean enabled = !Boolean.getBoolean("allotrope.parallel_entities.off");

    private static final int MIN_EXTRACT_ENTITIES = 160;
    private static final int MIN_SUBMIT_ENTITIES = 160;
    private static final int MIN_ASYNC_DEFERRED_ENTITIES = 10;
    private static final int CHUNK_SIZE = 8;
    private static final int STRIDE = InstanceLimits.STRIDE;
    private static final int NUM_WORKERS = Math.clamp(Runtime.getRuntime().availableProcessors() / 4, 2, 4);
    private static final int MAX_LANES = NUM_WORKERS + 1;

    private static final int TASK_NONE = 0;
    private static final int TASK_EXTRACT = 1;
    private static final int TASK_SUBMIT = 2;

    // Entity extraction per-slot status
    private static final byte EX_DONE = 0;
    private static final byte EX_SERIAL = 1;
    private static final byte EX_SERIAL_VISIBLE = 2;

    // Entity submit per-slot status
    private static final byte SUB_PRECOMPUTED = 0;
    private static final byte SUB_SERIAL = 1;
    private static final byte SUB_DEFERRED_SKIP = 2;

    private static final Lane[] LANES = new Lane[MAX_LANES];
    private static final Thread[] WORKERS = new Thread[NUM_WORKERS];
    private static final AtomicInteger GENERATION = new AtomicInteger(0);
    // Upper 32 bits = expected generation (odd), lower 32 bits = next chunk index.
    // Generation-tagged CAS makes stale cross-generation chunk claims mathematically impossible.
    private static final AtomicLong[] LANE_NEXT_CHUNK = new AtomicLong[MAX_LANES];
    private static final int[] LANE_END_CHUNK = new int[MAX_LANES];
    private static final AtomicInteger COMPLETED_CHUNKS = new AtomicInteger(0);
    private static volatile int currentTask = TASK_NONE;
    private static volatile int currentChunkCount;
    private static volatile int currentChunkSize;
    private static volatile int currentActiveLanes;
    private static volatile int currentFirstHomeLane;
    private static volatile boolean asyncSubmitActive;
    private static volatile long asyncSubmitFrame;
    private static volatile int asyncOpenGen;
    private static volatile int asyncUsedLanes;
    private static volatile long joinedDeferredFrame = -1;
    private static volatile int joinedDeferredLanes;
    private static volatile boolean poolStarted;
    private static volatile boolean replicasReady;
    private static volatile long frameCounter = 1;

    // Stage 1 shared read-only context
    private static Object[] extractSource = new Entity[256];
    private static Entity[] entitySnapshot = new Entity[256];
    private static EntityRenderState[] extractedStates = new EntityRenderState[256];
    private static float[] extractedPartials = new float[256];
    private static byte[] extractStatus = new byte[256];
    private static volatile int extractCount;
    private static volatile ClientLevel extractLevel;
    private static volatile LevelRenderer extractLevelRenderer;
    private static volatile Frustum extractFrustum;
    private static volatile DeltaTracker extractDelta;
    private static volatile TickRateManager extractTickRate;
    private static volatile Entity extractCameraEntity;
    private static volatile LocalPlayer extractPlayer;
    private static volatile double extractCamX, extractCamY, extractCamZ;
    private static volatile long extractFadeInMillis;
    private static volatile long extractGameTime;
    private static volatile int extractLightEpoch;

    // Stage 2 shared read-only context (flat snapshot array so LevelRenderState.entityRenderStates can be cleared safely)
    private static volatile List<EntityRenderState> submitStatesRef;
    private static EntityRenderState[] submitStateArray = new EntityRenderState[256];
    private static volatile int submitCount;
    private static volatile int lastSerialLivingSubmits;
    private static volatile long lastSubmitFrame = -1;
    private static volatile CameraRenderState submitCameraState;
    private static volatile double submitCamX, submitCamY, submitCamZ;
    private static volatile boolean deferredMode;
    private static final ReferenceOpenHashSet<EntityType<?>> DEFERRED_SAFE_TYPES = new ReferenceOpenHashSet<>();
    private static final Reference2IntOpenHashMap<EntityType<?>> DEFERRED_MAX_ORDER = new Reference2IntOpenHashMap<>();
    private static final java.util.Set<EntityType<?>> DEFERRED_BLACKLIST = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static volatile boolean hasDeferredBlacklist;
    private static int auditedSlotCount;
    private static volatile Model<?> deferredMarkerModel;
    private static volatile RenderType deferredMarkerRenderType;
    private static byte[] submitStatus = new byte[256];
    private static int[] submitLane = new int[256];
    private static int[] submitOpStart = new int[256];
    private static int[] submitOpCount = new int[256];
    private static Vec3[] submitShadowOffset = new Vec3[256];

    // Pooled batch tokens reused per frame on render thread (~6-16 batches instead of ~1,000 per-entity tokens)
    private static PrecomputedBatchToken[] batchPool = new PrecomputedBatchToken[32];
    private static int batchUsed;
    private static PrecomputedBatchToken[] openBatches = new PrecomputedBatchToken[16];
    private static Model<?>[] openBatchModels = new Model<?>[16];
    private static int openBatchCount;
    private static PrecomputedModelToken[] tokenPool = new PrecomputedModelToken[64];
    private static int tokenUsed;
    private static int lastExtractTotal;
    private static final PoseStack IDENTITY_POSE = new PoseStack();

    // Optional compatibility bridge for EntityCulling's Cullable interface (no hard dependency)
    private static final Class<?> CULLABLE_CLASS;
    private static final MethodHandle CULLABLE_IS_CULLED;
    private static final MethodHandle CULLABLE_SET_OUT_OF_CAMERA;

    static {
        Class<?> cc = null;
        MethodHandle isCulled = null;
        MethodHandle setOut = null;
        try {
            cc = Class.forName("dev.tr7zw.entityculling.access.Cullable");
            MethodHandles.Lookup lk = MethodHandles.publicLookup();
            isCulled = lk.findVirtual(cc, "isCulled", MethodType.methodType(boolean.class))
                    .asType(MethodType.methodType(boolean.class, Object.class));
            setOut = lk.findVirtual(cc, "setOutOfCamera", MethodType.methodType(void.class, boolean.class))
                    .asType(MethodType.methodType(void.class, Object.class, boolean.class));
        } catch (Throwable ignored) {
            cc = null;
            isCulled = null;
            setOut = null;
        }
        CULLABLE_CLASS = cc;
        CULLABLE_IS_CULLED = isCulled;
        CULLABLE_SET_OUT_OF_CAMERA = setOut;

        for (int i = 0; i < MAX_LANES; i++) {
            LANES[i] = new Lane(i);
            LANE_NEXT_CHUNK[i] = new AtomicLong(0L);
        }
        for (int i = 0; i < batchPool.length; i++) {
            batchPool[i] = new PrecomputedBatchToken();
        }
        for (int i = 0; i < tokenPool.length; i++) {
            tokenPool[i] = new PrecomputedModelToken();
        }
    }

    private ParallelEntityPipeline() {
    }

    public static boolean isReady() {
        return enabled && replicasReady;
    }

    /** True when Stage 2 already precomputed nearly all living entities this frame so {@link ParallelCubeBatch} can skip scanning. */
    public static boolean shouldSkipParallelCubeBatch() {
        return lastSubmitFrame == frameCounter && lastSerialLivingSubmits < 16;
    }

    public static void cancelDeferred() {
        drainAsyncIfRunning();
    }

    public static void endFrame() {
        drainAsyncIfRunning();
        if (submitCount > 0) {
            Arrays.fill(submitStateArray, 0, Math.min(submitCount, submitStateArray.length), null);
            submitCount = 0;
        }
        frameCounter++;
    }

    /** Ensures any in-flight async Stage 2 job completes before mutating shared pipeline state. */
    private static void drainAsyncIfRunning() {
        if (!asyncSubmitActive) return;
        int nChunks = currentChunkCount;
        if (COMPLETED_CHUNKS.get() < nChunks) {
            LANES[0].runSubmit(frameCounter, asyncOpenGen);
            while (COMPLETED_CHUNKS.get() < nChunks) {
                Thread.onSpinWait();
            }
        }
        GENERATION.set(asyncOpenGen + 1);
        currentTask = TASK_NONE;
        asyncSubmitActive = false;
    }

    /** Rebuilds per-worker EntityRenderer replica maps on resource reload (render thread only). */
    public static void rebuildReplicas(
            EntityRendererProvider.Context ctx,
            Map<EntityType<?>, EntityRenderer<?, ?>> mainRenderers
    ) {
        drainAsyncIfRunning();
        replicasReady = false;
        DEFERRED_SAFE_TYPES.clear();
        DEFERRED_MAX_ORDER.clear();
        DEFERRED_BLACKLIST.clear();
        hasDeferredBlacklist = false;
        deferredMarkerModel = null;
        try {
            // Assign dense renderer slots & primitive deferredMaxOrder directly onto EntityType instances
            int nextSlot = 0;
            for (Map.Entry<EntityType<?>, EntityRenderer<?, ?>> e : mainRenderers.entrySet()) {
                EntityType<?> type = e.getKey();
                EntityRenderer<?, ?> r = e.getValue();
                boolean audited = r != null && isAuditedVanillaLivingRenderer(r);
                int slot = audited ? nextSlot++ : -1;
                byte maxOrd = -1;
                if (r instanceof LivingEntityRenderer<?, ?, ?> ler && isDeferredSafeRenderer(r)) {
                    DEFERRED_SAFE_TYPES.add(type);
                    int ord = maxLayerOrderForRenderer(r);
                    DEFERRED_MAX_ORDER.put(type, ord);
                    maxOrd = (byte) ord;
                    if (deferredMarkerModel == null) {
                        deferredMarkerModel = ler.getModel();
                    }
                }
                if (type instanceof EntityTypeDeferredAccess acc) {
                    acc.allotrope$setRendererSlot(slot);
                    acc.allotrope$setDeferredMaxOrder(maxOrd);
                }
            }
            auditedSlotCount = nextSlot;
            LANES[0].setRenderers(mainRenderers, nextSlot);
            for (int l = 1; l < MAX_LANES; l++) {
                Map<EntityType<?>, EntityRenderer<?, ?>> map = EntityRenderers.createEntityRenderers(ctx);
                LANES[l].setRenderers(map, nextSlot);
            }
            replicasReady = true;
            Allotrope.LOG.info("[parallel_entities] Built {} worker renderer replicas ({} audited slots)", NUM_WORKERS, nextSlot);
        } catch (Throwable t) {
            replicasReady = false;
            Allotrope.LOG.warn("[parallel_entities] Failed to build renderer replicas; falling back to serial", t);
        }
    }

    /** Pre-warms worker threads at the start of {@code LevelExtractor.extract} only when the scene has enough entities. */
    public static void prewarm() {
        if (!enabled || !replicasReady || lastExtractTotal < MIN_EXTRACT_ENTITIES) return;
        ensurePool();
        int wake = Math.min((lastExtractTotal - 64) / 48, NUM_WORKERS);
        for (int w = 0; w < wake; w++) {
            LockSupport.unpark(WORKERS[w]);
        }
    }

    private static void ensurePool() {
        if (poolStarted) return;
        synchronized (ParallelEntityPipeline.class) {
            if (poolStarted) return;
            for (int w = 0; w < NUM_WORKERS; w++) {
                final Lane lane = LANES[w + 1];
                Thread t = new Thread(() -> workerLoop(lane), "Allotrope-EntityWorker-" + w);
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
                    if (spins < 1200) {
                        Thread.onSpinWait();
                        spins++;
                    } else {
                        LockSupport.park();
                        spins = 0;
                    }
                }
            }
            seenGen = g;
            int task = currentTask;
            try {
                if (task == TASK_EXTRACT) {
                    lane.runExtract(g);
                } else if (task == TASK_SUBMIT) {
                    lane.runSubmit(frameCounter, g);
                }
            } catch (Throwable t) {
                Allotrope.LOG.error("[parallel_entities] Worker {} unexpected error in task {}", lane.id, task, t);
            }
        }
    }

    /**
     * Stage 1: parallel visibility culling + {@code createRenderState} extraction.
     * Returns {@code true} if handled (vanilla loop should be cancelled).
     */
    public static boolean extractVisibleEntities(
            Minecraft mc,
            ClientLevel level,
            LevelRenderer levelRenderer,
            Camera camera,
            Frustum frustum,
            DeltaTracker deltaTracker,
            LevelRenderState levelRenderState,
            SerialEntityExtractor serialFallback
    ) {
        if (!enabled || !replicasReady || level == null) {
            return false;
        }
        drainAsyncIfRunning();

        // Zero-copy cached array snapshot from EntityLookup (invalidated only on entity add/remove)
        Object[] src = null;
        int total = 0;
        boolean copiedLocal = false;
        LevelEntityGetter<Entity> getter = level.getEntityStorage().getEntityGetter();
        if (getter instanceof LevelEntityGetterAdapter<?> adapter
                && ((LevelEntityGetterAdapterAccessor<?>) adapter).allotrope$visibleEntities() instanceof EntityLookupSnapshotAccess snapAcc) {
            src = snapAcc.allotrope$snapshot();
            total = snapAcc.allotrope$snapshotSize();
            lastExtractTotal = total;
            if (total < MIN_EXTRACT_ENTITIES) {
                return false;
            }
            if (extractedStates.length < total) {
                growExtractArrays(Math.max(total, extractedStates.length << 1));
            }
        } else {
            for (Entity e : level.entitiesForRendering()) {
                if (total == entitySnapshot.length) {
                    growExtractArrays(entitySnapshot.length << 1);
                }
                entitySnapshot[total++] = e;
            }
            lastExtractTotal = total;
            if (total < MIN_EXTRACT_ENTITIES) {
                Arrays.fill(entitySnapshot, 0, total, null);
                return false;
            }
            src = entitySnapshot;
            copiedLocal = true;
        }
        extractSource = src;

        Vec3 camPos = camera.position();
        double camX = camPos.x(), camY = camPos.y(), camZ = camPos.z();
        TickRateManager tickRate = level.tickRateManager();
        double viewScale = Math.clamp((double) mc.options.getEffectiveRenderDistance() / 8.0, 1.0, 2.5)
                * mc.options.entityDistanceScaling().get();
        Entity.setViewScale(viewScale);
        long fadeInMillis = net.minecraft.util.Util.toMillis(mc.options.chunkSectionFadeInTime().get());

        ensurePool();

        int chunkSize = CHUNK_SIZE;
        int numChunks = (total + chunkSize - 1) / chunkSize;

        int wake = Math.min(Math.min(numChunks - 1, (total - 64) / 48), NUM_WORKERS);
        int activeLanes = wake + 1;
        int openGen = GENERATION.get() + 1; // odd = open
        partitionChunks(openGen, numChunks, 0, activeLanes);

        extractCount = total;
        extractLevel = level;
        extractLevelRenderer = levelRenderer;
        extractFrustum = frustum;
        extractDelta = deltaTracker;
        extractTickRate = tickRate;
        extractCameraEntity = camera.entity();
        extractPlayer = mc.player;
        extractCamX = camX;
        extractCamY = camY;
        extractCamZ = camZ;
        extractFadeInMillis = fadeInMillis;
        extractGameTime = level.getGameTime();
        extractLightEpoch = LightEpoch.current();
        currentChunkSize = chunkSize;
        currentChunkCount = numChunks;
        currentFirstHomeLane = 0;
        currentActiveLanes = activeLanes;
        currentTask = TASK_EXTRACT;
        COMPLETED_CHUNKS.set(0);

        GENERATION.set(openGen);
        for (int w = 0; w < wake; w++) {
            LockSupport.unpark(WORKERS[w]);
        }

        LANES[0].runExtract(openGen);

        while (COMPLETED_CHUNKS.get() < numChunks) {
            Thread.onSpinWait();
        }
        GENERATION.set(openGen + 1); // even = closed
        currentTask = TASK_NONE;

        // Assemble entityRenderStates in exact original entity order
        List<EntityRenderState> out = levelRenderState.entityRenderStates;
        Entity camEnt = extractCameraEntity;
        boolean camDetached = camera.isDetached();
        boolean camSleeping = camEnt instanceof LivingEntity le && le.isSleeping();

        for (int i = 0; i < total; i++) {
            Entity e = (Entity) src[i];
            if (copiedLocal) {
                entitySnapshot[i] = null;
            }
            byte st = extractStatus[i];
            if (st == EX_DONE) {
                EntityRenderState rs = extractedStates[i];
                extractedStates[i] = null;
                if (rs != null) {
                    out.add(rs);
                }
            } else if (st == EX_SERIAL_VISIBLE) {
                EntityRenderState rs = serialFallback.extractOnly(e, extractedPartials[i]);
                if (rs != null) {
                    out.add(rs);
                }
            } else {
                // EX_SERIAL: full vanilla visibility + camera checks + xOld/yOld/zOld + extract
                float pt = deltaTracker.getGameTimeDeltaPartialTick(!tickRate.isEntityFrozen(e));
                if (!serialFallback.isVisible(e, frustum, camX, camY, camZ, pt, fadeInMillis)) {
                    continue;
                }
                if (e == camEnt && !camDetached && !camSleeping) {
                    continue;
                }
                if (e instanceof LocalPlayer && camEnt != e) {
                    continue;
                }
                if (e.tickCount == 0) {
                    e.xOld = e.getX();
                    e.yOld = e.getY();
                    e.zOld = e.getZ();
                }
                EntityRenderState rs = serialFallback.extractOnly(e, pt);
                if (rs != null) {
                    out.add(rs);
                }
            }
        }
        levelRenderState.lastEntityRenderStateCount = out.size();

        // Launch Stage 2 (submit + setupAnim + 112B cuboid emission) ASYNCHRONOUSLY on worker lanes 1..wake
        // while the render thread proceeds to extract block entities, weather, sky, particles, HUD, and submitBE!
        int outSize = out.size();
        CameraRenderState camState = levelRenderState.cameraRenderState;
        if (CubeModel.enabled && outSize >= MIN_ASYNC_DEFERRED_ENTITIES && camState != null && camState.pos != null) {
            launchAsyncSubmit(out, outSize, camState, outSize);
        }
        return true;
    }

    /**
     * Called at {@code LevelExtractor.extractVisibleEntities} RETURN when Stage 1 ran serially (e.g. {@code normal}
     * or {@code homestead} with fewer than 160 total entities). Launches async Stage 2 on 1-2 workers whenever at
     * least {@link #MIN_ASYNC_DEFERRED_ENTITIES} deferred-eligible living mobs are visible, offloading entity
     * submission and cuboid emission completely off the render thread with zero Stage 1 sync overhead.
     */
    public static void maybeLaunchDeferredAfterSerialExtract(LevelRenderState levelRenderState) {
        if (!enabled || !replicasReady || !CubeModel.enabled || asyncSubmitActive || deferredMarkerModel == null) {
            return;
        }
        List<EntityRenderState> states = levelRenderState.entityRenderStates;
        int total = states.size();
        if (total < MIN_ASYNC_DEFERRED_ENTITIES) {
            return;
        }
        CameraRenderState camState = levelRenderState.cameraRenderState;
        if (camState == null || camState.pos == null) {
            return;
        }
        int eligible = 0;
        for (int i = 0; i < total; i++) {
            if (isDeferredEligibleState(states.get(i))) {
                eligible++;
            }
        }
        if (eligible >= MIN_ASYNC_DEFERRED_ENTITIES) {
            launchAsyncSubmit(states, total, camState, eligible);
        }
    }

    private static void launchAsyncSubmit(
            List<EntityRenderState> states, int total, CameraRenderState camState, int eligibleHint
    ) {
        if (deferredMarkerModel == null) return;
        ensureSubmitCapacity(total);
        ensurePool();
        int chunkSize = CHUNK_SIZE;
        int numChunks = (total + chunkSize - 1) / chunkSize;
        int wake = Math.clamp(Math.min(numChunks, Math.max(1, (eligibleHint + 39) / 48)), 1, NUM_WORKERS);

        // Assign all chunks as home slices to worker lanes 1..wake; render thread joins ONLY at ModelFeatureRenderer.buildGroup!
        int openGen = GENERATION.get() + 1;
        partitionChunks(openGen, numChunks, 1, wake + 1);
        for (int l = 0; l <= wake; l++) {
            LANES[l].resetSubmit();
        }

        Vec3 camPos = camState.pos;
        submitStatesRef = states;
        for (int i = 0; i < total; i++) {
            submitStateArray[i] = states.get(i);
        }
        submitCount = total;
        submitCameraState = camState;
        submitCamX = camPos.x();
        submitCamY = camPos.y();
        submitCamZ = camPos.z();
        deferredMode = true;
        currentChunkSize = chunkSize;
        currentChunkCount = numChunks;
        currentFirstHomeLane = 1;
        currentActiveLanes = wake + 1;
        currentTask = TASK_SUBMIT;
        COMPLETED_CHUNKS.set(0);

        asyncOpenGen = openGen;
        asyncSubmitFrame = frameCounter;
        asyncUsedLanes = wake;
        asyncSubmitActive = true;
        GENERATION.set(openGen);
        for (int w = 0; w < wake; w++) {
            LockSupport.unpark(WORKERS[w]);
        }
    }

    /**
     * Stage 2: when async deferred Stage 2 is already in flight on worker lanes {@code 1..wake}, submits only
     * {@link DeferredPrecomputedToken} markers (for active orders {@code 0..maxOrder}) + serial/non-deferred entities
     * + shadows WITHOUT blocking, letting workers overlap with block entities, items, shadows, and phase draining
     * until {@link #joinAndFlushDeferred}.
     */
    @SuppressWarnings("unchecked")
    public static boolean submitEntities(
            EntityRenderDispatcher dispatcher,
            PoseStack poseStack,
            LevelRenderState levelRenderState,
            SubmitNodeCollector collector
    ) {
        if (!enabled || !replicasReady || !CubeModel.enabled) {
            drainAsyncIfRunning();
            return false;
        }
        List<EntityRenderState> states = levelRenderState.entityRenderStates;
        int total = states.size();
        if (total < MIN_ASYNC_DEFERRED_ENTITIES) {
            drainAsyncIfRunning();
            return false;
        }

        Vec3 camPos = levelRenderState.cameraRenderState.pos;
        double camX = camPos.x(), camY = camPos.y(), camZ = camPos.z();
        CameraRenderState camState = levelRenderState.cameraRenderState;

        if (asyncSubmitActive
                && deferredMode
                && asyncSubmitFrame == frameCounter
                && submitStatesRef == states
                && submitCount == total
                && submitCamX == camX && submitCamY == camY && submitCamZ == camZ
                && deferredMarkerModel != null) {
            // DEFERRED FAST PATH: DO NOT JOIN YET! Let workers keep running while we submit serial entities + shadows,
            // drainPhases, ItemFeatureRenderer, and ShadowFeatureRenderer!
            int serialLiving = 0;
            int maxOrder = 0;
            for (int i = 0; i < total; i++) {
                EntityRenderState s = states.get(i);
                int ord = deferredMaxOrderForState(s);
                if (ord >= 0) {
                    if (ord > maxOrder) maxOrder = ord;
                    if (!s.shadowPieces.isEmpty()) {
                        poseStack.pushPose();
                        poseStack.translate(s.x - camX, s.y - camY, s.z - camZ);
                        collector.submitShadow(poseStack, s.shadowRadius, s.shadowPieces);
                        poseStack.popPose();
                    }
                } else {
                    if (s instanceof LivingEntityRenderState) {
                        serialLiving++;
                    }
                    dispatcher.submit(s, camState, s.x - camX, s.y - camY, s.z - camZ, poseStack, collector);
                }
            }
            RenderType markerRt = deferredMarkerRenderType;
            if (markerRt == null) {
                markerRt = deferredMarkerRenderType = RenderTypes.entityCutout(TextureAtlas.LOCATION_BLOCKS);
            }
            for (int ord = 0; ord <= maxOrder; ord++) {
                collector.order(ord).submitModel(
                        (Model<Object>) deferredMarkerModel,
                        DeferredPrecomputedToken.forOrder(ord),
                        IDENTITY_POSE, markerRt, 0, 0, -1, null, 0);
            }
            lastSerialLivingSubmits = serialLiving;
            lastSubmitFrame = frameCounter;
            return true;
        }

        if (total < MIN_SUBMIT_ENTITIES) {
            drainAsyncIfRunning();
            return false;
        }

        // Synchronous fallback path (e.g. camera moved between extract and submit)
        drainAsyncIfRunning();
        for (int i = 0; i < batchUsed; i++) {
            batchPool[i].clear();
        }
        batchUsed = 0;
        openBatchCount = 0;
        for (int i = 0; i < tokenUsed; i++) {
            tokenPool[i].clear();
        }
        tokenUsed = 0;

        ensureSubmitCapacity(total);
        ensurePool();
        int chunkSize = CHUNK_SIZE;
        int numChunks = (total + chunkSize - 1) / chunkSize;
        int wake = Math.min(Math.min(numChunks - 1, (total - 64) / 48), NUM_WORKERS);
        int activeLanes = wake + 1;
        int usedLanes = wake;
        int openGen = GENERATION.get() + 1;
        partitionChunks(openGen, numChunks, 0, activeLanes);

        for (int l = 0; l <= wake; l++) {
            LANES[l].resetSubmit();
        }

        submitStatesRef = states;
        for (int i = 0; i < total; i++) {
            submitStateArray[i] = states.get(i);
        }
        submitCount = total;
        submitCameraState = camState;
        submitCamX = camX;
        submitCamY = camY;
        submitCamZ = camZ;
        deferredMode = false;
        currentChunkSize = chunkSize;
        currentChunkCount = numChunks;
        currentFirstHomeLane = 0;
        currentActiveLanes = activeLanes;
        currentTask = TASK_SUBMIT;
        COMPLETED_CHUNKS.set(0);

        GENERATION.set(openGen);
        for (int w = 0; w < wake; w++) {
            LockSupport.unpark(WORKERS[w]);
        }

        LANES[0].runSubmit(frameCounter, openGen);

        while (COMPLETED_CHUNKS.get() < numChunks) {
            Thread.onSpinWait();
        }
        GENERATION.set(openGen + 1);
        currentTask = TASK_NONE;

        for (int ord = 0; ord < DeferredPrecomputedToken.MAX_ORDERS; ord++) {
            for (int l = 0; l <= usedLanes; l++) {
                Lane lane = LANES[l];
                int bc = lane.rtBucketCount;
                LaneBucket[] bks = lane.rtBuckets;
                for (int b = 0; b < bc; b++) {
                    LaneBucket bk = bks[b];
                    if (bk.boxes > 0 && bk.order == ord) {
                        appendToOpenBatch(bk.rt, bk.pipeline, bk.model, bk.bufPtr, bk.boxes);
                    }
                }
            }
            flushOpenBatches(collector, ord);
        }

        int serialLiving = 0;
        for (int i = 0; i < total; i++) {
            EntityRenderState s = states.get(i);
            if (submitStatus[i] == SUB_SERIAL) {
                if (s instanceof LivingEntityRenderState) {
                    serialLiving++;
                }
                dispatcher.submit(s, camState, s.x - camX, s.y - camY, s.z - camZ, poseStack, collector);
                continue;
            }
            if (!s.shadowPieces.isEmpty()) {
                Vec3 off = submitShadowOffset[i];
                poseStack.pushPose();
                poseStack.translate(s.x - camX + off.x, s.y - camY + off.y, s.z - camZ + off.z);
                collector.submitShadow(poseStack, s.shadowRadius, s.shadowPieces);
                poseStack.popPose();
            }
        }
        lastSerialLivingSubmits = serialLiving;
        lastSubmitFrame = frameCounter;
        return true;
    }

    /**
     * Called from {@code ModelFeatureRendererMixin} when {@link DeferredPrecomputedToken} for {@code order} is prepared:
     * joins any remaining async Stage 2 chunks once on the first order group (usually already 100% done!) and streams
     * all contiguous per-lane {@link LaneBucket} buffers for {@code order} directly into {@link CubeBatch}es.
     */
    public static void joinAndFlushDeferred(RenderTypeFeatureRenderer.Group group, int order) {
        int usedLanes;
        if (asyncSubmitActive) {
            usedLanes = asyncUsedLanes;
            int nChunks = currentChunkCount;
            if (COMPLETED_CHUNKS.get() < nChunks) {
                LANES[0].runSubmit(frameCounter, asyncOpenGen);
                while (COMPLETED_CHUNKS.get() < nChunks) {
                    Thread.onSpinWait();
                }
            }
            GENERATION.set(asyncOpenGen + 1);
            currentTask = TASK_NONE;
            asyncSubmitActive = false;
            joinedDeferredFrame = frameCounter;
            joinedDeferredLanes = usedLanes;
        } else if (joinedDeferredFrame == frameCounter) {
            usedLanes = joinedDeferredLanes;
        } else {
            return;
        }

        // Group lane buckets for this order by RenderType (at most ~4-8 RenderTypes)
        for (int i = 0; i < batchUsed; i++) {
            batchPool[i].clear();
        }
        batchUsed = 0;
        openBatchCount = 0;

        for (int l = 0; l <= usedLanes; l++) {
            Lane lane = LANES[l];
            int bc = lane.rtBucketCount;
            LaneBucket[] bks = lane.rtBuckets;
            for (int b = 0; b < bc; b++) {
                LaneBucket bk = bks[b];
                if (bk.boxes > 0 && bk.order == order) {
                    appendToOpenBatch(bk.rt, bk.pipeline, bk.model, bk.bufPtr, bk.boxes);
                }
            }
        }

        // Stream directly into CubeBatches on the current ModelFeatureRenderer group
        int n = openBatchCount;
        for (int i = 0; i < n; i++) {
            PrecomputedBatchToken batchTok = openBatches[i];
            openBatches[i] = null;
            openBatchModels[i] = null;
            int totalBoxes = batchTok.totalBoxes;
            if (totalBoxes <= 0) continue;
            RenderType type = batchTok.renderType;
            int spanCount = batchTok.spanCount;
            long[] ptrs = batchTok.ptrs;
            int[] boxes = batchTok.boxes;
            if (totalBoxes <= CubeBatch.MAX_BOXES) {
                CubeBatch cb = new CubeBatch(group, type, batchTok.pipeline);
                cb.appendSpans(ptrs, boxes, 0, spanCount, totalBoxes);
            } else {
                CubeBatch cb = null;
                int idx = 0;
                while (idx < spanCount) {
                    if (cb == null || cb.remainingBoxes() < boxes[idx]) {
                        cb = new CubeBatch(group, type, batchTok.pipeline);
                    }
                    int cap = cb.remainingBoxes();
                    int runStart = idx;
                    int runBoxes = 0;
                    while (idx < spanCount && runBoxes + boxes[idx] <= cap) {
                        runBoxes += boxes[idx];
                        idx++;
                    }
                    cb.appendSpans(ptrs, boxes, runStart, idx - runStart, runBoxes);
                }
            }
        }
        openBatchCount = 0;
    }

    private static int maxLayerOrderForRenderer(EntityRenderer<?, ?> r) {
        return switch (r.getClass().getSimpleName()) {
            case "VillagerRenderer" -> 3;
            case "SheepRenderer", "PigRenderer", "HorseRenderer", "DonkeyRenderer", "CamelRenderer",
                 "LlamaRenderer", "WolfRenderer", "CatRenderer", "CreeperRenderer" -> 1;
            default -> 0;
        };
    }

    private static int deferredMaxOrderForState(EntityRenderState s) {
        if (!(s instanceof LivingEntityRenderState)
                || s instanceof AvatarRenderState
                || s.displayFireAnimation
                || s.nameTag != null
                || s.leashStates != null
                || s.outlineColor != 0
                || (s instanceof HoldingEntityRenderState h && !h.heldItem.isEmpty())) {
            return -1;
        }
        EntityType<?> type = s.entityType;
        if (type instanceof EntityTypeDeferredAccess acc) {
            return acc.allotrope$deferredMaxOrder();
        }
        if (!DEFERRED_SAFE_TYPES.contains(type) || (hasDeferredBlacklist && DEFERRED_BLACKLIST.contains(type))) {
            return -1;
        }
        return DEFERRED_MAX_ORDER.getOrDefault(type, 0);
    }

    private static boolean isDeferredEligibleState(EntityRenderState s) {
        return deferredMaxOrderForState(s) >= 0;
    }

    private static void blacklistDeferredType(EntityType<?> type) {
        if (type instanceof EntityTypeDeferredAccess acc) {
            acc.allotrope$setDeferredMaxOrder((byte) -1);
        }
        DEFERRED_BLACKLIST.add(type);
        hasDeferredBlacklist = true;
    }

    private static boolean isDeferredSafeRenderer(EntityRenderer<?, ?> r) {
        if (!isAuditedVanillaLivingRenderer(r)) return false;
        return switch (r.getClass().getSimpleName()) {
            case "CowRenderer", "SheepRenderer", "PigRenderer", "ChickenRenderer", "VillagerRenderer",
                 "MushroomCowRenderer", "HorseRenderer", "DonkeyRenderer", "CamelRenderer", "GoatRenderer",
                 "LlamaRenderer", "WolfRenderer", "CatRenderer", "FoxRenderer", "RabbitRenderer",
                 "PandaRenderer", "PolarBearRenderer", "OcelotRenderer", "TurtleRenderer", "BeeRenderer",
                 "FrogRenderer", "AxolotlRenderer", "ArmadilloRenderer", "SnifferRenderer", "SquidRenderer",
                 "GlowSquidRenderer", "DolphinRenderer", "IronGolemRenderer", "SnowGolemRenderer",
                 "CreeperRenderer", "HoglinRenderer", "ZoglinRenderer", "StriderRenderer", "RavagerRenderer",
                 "CodRenderer", "SalmonRenderer", "TropicalFishRenderer", "PufferfishRenderer",
                 "TadpoleRenderer", "BatRenderer", "ParrotRenderer", "SilverfishRenderer", "EndermiteRenderer" -> true;
            default -> false;
        };
    }

    private static void appendToOpenBatch(RenderType rt, CubePipeline pipeline, Model<?> model, long ptr, int boxes) {
        int n = openBatchCount;
        for (int i = 0; i < n; i++) {
            PrecomputedBatchToken b = openBatches[i];
            if (b.renderType == rt) {
                b.addSpan(ptr, boxes);
                return;
            }
        }
        PrecomputedBatchToken b = allocBatchToken();
        b.init(rt, pipeline);
        b.addSpan(ptr, boxes);
        if (n == openBatches.length) {
            openBatches = Arrays.copyOf(openBatches, n << 1);
            openBatchModels = Arrays.copyOf(openBatchModels, n << 1);
        }
        openBatches[n] = b;
        openBatchModels[n] = model;
        openBatchCount = n + 1;
    }

    @SuppressWarnings("unchecked")
    private static void flushOpenBatches(SubmitNodeCollector collector, int order) {
        int n = openBatchCount;
        if (n == 0) return;
        OrderedSubmitNodeCollector col = collector.order(order);
        for (int i = 0; i < n; i++) {
            PrecomputedBatchToken b = openBatches[i];
            Model<Object> rawM = (Model<Object>) openBatchModels[i];
            openBatches[i] = null;
            openBatchModels[i] = null;
            col.submitModel(rawM, b, IDENTITY_POSE, b.renderType, 0, 0, -1, null, 0);
        }
        openBatchCount = 0;
    }

    /** Partitions chunks into generation-tagged home slices across lanes {@code [firstLane .. endLane)}. */
    private static void partitionChunks(int openGen, int numChunks, int firstLane, int endLane) {
        long genHi = ((long) openGen) << 32;
        int span = endLane - firstLane;
        int base = numChunks / span;
        int rem = numChunks % span;
        int cursor = 0;
        for (int l = 0; l < firstLane; l++) {
            LANE_END_CHUNK[l] = 0;
            LANE_NEXT_CHUNK[l].set(genHi);
        }
        for (int l = firstLane; l < endLane; l++) {
            int count = base + ((l - firstLane) < rem ? 1 : 0);
            int start = cursor;
            cursor += count;
            LANE_END_CHUNK[l] = cursor;
            LANE_NEXT_CHUNK[l].set(genHi | (start & 0xFFFFFFFFL));
        }
        for (int l = endLane; l < MAX_LANES; l++) {
            LANE_END_CHUNK[l] = 0;
            LANE_NEXT_CHUNK[l].set(genHi);
        }
    }

    private static int claimFromLane(int laneIdx, int expectedGen) {
        AtomicLong cell = LANE_NEXT_CHUNK[laneIdx];
        int end = LANE_END_CHUNK[laneIdx];
        while (true) {
            long cur = cell.get();
            if ((int) (cur >>> 32) != expectedGen) {
                return -2; // generation advanced; abort immediately
            }
            int c = (int) cur;
            if (c >= end) {
                return -1; // this lane exhausted
            }
            long next = (((long) expectedGen) << 32) | ((c + 1) & 0xFFFFFFFFL);
            if (cell.compareAndSet(cur, next)) {
                return c;
            }
        }
    }

    private static int claimChunk(int laneId, int expectedGen, int firstLane, int endLane) {
        if (laneId >= firstLane && laneId < endLane) {
            int c = claimFromLane(laneId, expectedGen);
            if (c >= 0) return c;
            if (c == -2) return -1;
        }
        int span = endLane - firstLane;
        int startOff = (laneId >= firstLane && laneId < endLane) ? (laneId - firstLane + 1) : 0;
        for (int i = 0; i < span; i++) {
            int other = firstLane + ((startOff + i) % span);
            if (other == laneId) continue;
            int c = claimFromLane(other, expectedGen);
            if (c >= 0) return c;
            if (c == -2) return -1;
        }
        return -1;
    }

    private static PrecomputedBatchToken allocBatchToken() {
        if (batchUsed == batchPool.length) {
            int oldLen = batchPool.length;
            batchPool = Arrays.copyOf(batchPool, oldLen << 1);
            for (int i = oldLen; i < batchPool.length; i++) {
                batchPool[i] = new PrecomputedBatchToken();
            }
        }
        return batchPool[batchUsed++];
    }

    private static PrecomputedModelToken allocToken() {
        if (tokenUsed == tokenPool.length) {
            int oldLen = tokenPool.length;
            tokenPool = Arrays.copyOf(tokenPool, oldLen << 1);
            for (int i = oldLen; i < tokenPool.length; i++) {
                tokenPool[i] = new PrecomputedModelToken();
            }
        }
        return tokenPool[tokenUsed++];
    }

    private static boolean isAuditedVanillaLivingRenderer(EntityRenderer<?, ?> r) {
        if (!(r instanceof LivingEntityRenderer<?, ?, ?>)) {
            return false;
        }
        String name = r.getClass().getName();
        return name.startsWith("net.minecraft.client.renderer.entity.")
                && !name.endsWith("ArmorStandRenderer");
    }

    private static boolean hasNoEquipment(LivingEntity le) {
        if (le instanceof LivingEntityEquipmentAccessor acc
                && acc.allotrope$equipment() instanceof EntityEquipmentAccess eq) {
            return eq.allotrope$hasNoHandOrArmor();
        }
        return le.getItemBySlot(EquipmentSlot.MAINHAND).isEmpty()
                && le.getItemBySlot(EquipmentSlot.OFFHAND).isEmpty()
                && le.getItemBySlot(EquipmentSlot.HEAD).isEmpty()
                && le.getItemBySlot(EquipmentSlot.CHEST).isEmpty()
                && le.getItemBySlot(EquipmentSlot.LEGS).isEmpty()
                && le.getItemBySlot(EquipmentSlot.FEET).isEmpty();
    }

    private static void growExtractArrays(int nextCap) {
        entitySnapshot = Arrays.copyOf(entitySnapshot, nextCap);
        extractedStates = Arrays.copyOf(extractedStates, nextCap);
        extractedPartials = Arrays.copyOf(extractedPartials, nextCap);
        extractStatus = Arrays.copyOf(extractStatus, nextCap);
    }

    private static void ensureSubmitCapacity(int n) {
        if (submitStatus.length < n) {
            int cap = Math.max(n, submitStatus.length << 1);
            submitStateArray = Arrays.copyOf(submitStateArray, cap);
            submitStatus = new byte[cap];
            submitLane = new int[cap];
            submitOpStart = new int[cap];
            submitOpCount = new int[cap];
            submitShadowOffset = new Vec3[cap];
        }
    }

    public interface SerialEntityExtractor {
        boolean isVisible(Entity e, Frustum frustum, double camX, double camY, double camZ, float partialTick, long fadeInMillis);
        EntityRenderState extractOnly(Entity e, float partialTick);
    }

    /** Contiguous per-(order, RenderType) native instance buffer owned by one {@link Lane}. */
    private static final class LaneBucket {
        int order;
        RenderType rt;
        CubePipeline pipeline;
        Model<?> model;
        long bufPtr;
        int bufCap;
        int bufPos;
        int boxes;

        void reset(int order, RenderType rt, CubePipeline pipeline, Model<?> model) {
            this.order = order;
            this.rt = rt;
            this.pipeline = pipeline;
            this.model = model;
            this.bufPos = 0;
            this.boxes = 0;
        }

        void clearRefs() {
            this.rt = null;
            this.pipeline = null;
            this.model = null;
            this.bufPos = 0;
            this.boxes = 0;
        }

        void ensureBuffer(int neededBytes) {
            if (bufCap >= neededBytes) return;
            int nextCap = Math.max(neededBytes, Math.max(16384, bufCap << 1));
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
    }

    private static final class Lane {
        final int id;
        // Dense array indexed by EntityTypeDeferredAccess.allotrope$rendererSlot() (O(1) array load, 0 hashing!)
        EntityRenderer<?, ?>[] auditedBySlot = new EntityRenderer<?, ?>[0];
        // Fallback map when EntityTypeDeferredMixin is not present
        Reference2ReferenceOpenHashMap<EntityType<?>, EntityRenderer<?, ?>> auditedRenderers;
        final PoseStack poseStack = new PoseStack();
        final Matrix4f[] m4 = new Matrix4f[CubeModel.MAX_DEPTH];
        final Matrix3f[] m3 = new Matrix3f[CubeModel.MAX_DEPTH];
        final Quaternionf quat = new Quaternionf();
        final IdentityHashMap<Model<?>, LaneCache> modelCaches = new IdentityHashMap<>(32);
        final WorkerRecorder recorder;

        // Per-RenderType contiguous buckets (typically 4-8 active per frame, reused across frames)
        LaneBucket[] rtBuckets = new LaneBucket[16];
        int rtBucketCount;

        Lane(int id) {
            this.id = id;
            this.recorder = new WorkerRecorder(this);
            for (int i = 0; i < CubeModel.MAX_DEPTH; i++) {
                m4[i] = new Matrix4f();
                m3[i] = new Matrix3f();
            }
            for (int i = 0; i < rtBuckets.length; i++) {
                rtBuckets[i] = new LaneBucket();
            }
        }

        void setRenderers(Map<EntityType<?>, EntityRenderer<?, ?>> map, int slotCount) {
            for (LaneCache lc : modelCaches.values()) {
                lc.clear();
            }
            modelCaches.clear();
            EntityRenderer<?, ?>[] bySlot = new EntityRenderer<?, ?>[slotCount];
            Reference2ReferenceOpenHashMap<EntityType<?>, EntityRenderer<?, ?>> fast =
                    new Reference2ReferenceOpenHashMap<>(map.size() * 2, 0.5f);
            for (Map.Entry<EntityType<?>, EntityRenderer<?, ?>> e : map.entrySet()) {
                EntityType<?> type = e.getKey();
                EntityRenderer<?, ?> r = e.getValue();
                if (r != null && isAuditedVanillaLivingRenderer(r)) {
                    fast.put(type, r);
                    if (type instanceof EntityTypeDeferredAccess acc) {
                        int slot = acc.allotrope$rendererSlot();
                        if (slot >= 0 && slot < slotCount) {
                            bySlot[slot] = r;
                        }
                    }
                }
            }
            this.auditedBySlot = bySlot;
            this.auditedRenderers = fast;
        }

        EntityRenderer<?, ?> auditedRendererFor(EntityType<?> type) {
            if (type instanceof EntityTypeDeferredAccess acc) {
                int slot = acc.allotrope$rendererSlot();
                EntityRenderer<?, ?>[] arr = this.auditedBySlot;
                return (slot >= 0 && slot < arr.length) ? arr[slot] : null;
            }
            return this.auditedRenderers.get(type);
        }

        void resetSubmit() {
            for (int i = 0; i < rtBucketCount; i++) {
                rtBuckets[i].clearRefs();
            }
            rtBucketCount = 0;
        }

        LaneBucket bucketFor(int order, RenderType rt, CubePipeline pipeline, Model<?> model) {
            int n = rtBucketCount;
            LaneBucket[] bks = rtBuckets;
            for (int i = 0; i < n; i++) {
                LaneBucket b = bks[i];
                if (b.order == order && b.rt == rt) {
                    return b;
                }
            }
            if (n == bks.length) {
                int oldLen = bks.length;
                bks = rtBuckets = Arrays.copyOf(bks, oldLen << 1);
                for (int i = oldLen; i < bks.length; i++) {
                    bks[i] = new LaneBucket();
                }
            }
            LaneBucket b = bks[n];
            b.reset(order, rt, pipeline, model);
            rtBucketCount = n + 1;
            return b;
        }

        @SuppressWarnings("unchecked")
        void runExtract(int expectedGen) {
            int total = extractCount;
            int cSize = currentChunkSize;
            int firstLane = currentFirstHomeLane;
            int activeLanes = currentActiveLanes;
            ClientLevel level = extractLevel;
            LevelRenderer lr = extractLevelRenderer;
            Frustum frustum = extractFrustum;
            DeltaTracker delta = extractDelta;
            TickRateManager tickRate = extractTickRate;
            Entity camEnt = extractCameraEntity;
            LocalPlayer player = extractPlayer;
            double camX = extractCamX, camY = extractCamY, camZ = extractCamZ;
            long fadeIn = extractFadeInMillis;
            long gameTime = extractGameTime;
            int lightEpoch = extractLightEpoch;
            Object[] src = extractSource;

            while (GENERATION.get() == expectedGen) {
                int chunk = claimChunk(this.id, expectedGen, firstLane, activeLanes);
                if (chunk < 0) break;
                int start = chunk * cSize;
                int end = Math.min(start + cSize, total);
                try {
                    for (int i = start; i < end; i++) {
                        Entity e = (Entity) src[i];
                        if (e == null || !(e instanceof LivingEntity le) || e instanceof Player
                                || e == camEnt || e.tickCount == 0
                                || e.hasCustomName() || e.isCustomNameVisible()
                                || e.isPassenger() || !e.getPassengers().isEmpty()
                                || (e instanceof Leashable leash && leash.getLeashData() != null && leash.getLeashHolder() != null)
                                || !hasNoEquipment(le)) {
                            extractStatus[i] = EX_SERIAL;
                            continue;
                        }
                        EntityRenderer<Entity, ?> r = (EntityRenderer<Entity, ?>) auditedRendererFor(e.getType());
                        if (r == null) {
                            extractStatus[i] = EX_SERIAL;
                            continue;
                        }
                        float pt = delta.getGameTimeDeltaPartialTick(!tickRate.isEntityFrozen(e));
                        try {
                            if (!r.shouldRender(e, frustum, camX, camY, camZ, pt)) {
                                if (player != null && e.hasIndirectPassenger(player)) {
                                    extractStatus[i] = EX_SERIAL;
                                    continue;
                                }
                                extractedStates[i] = null;
                                extractStatus[i] = EX_DONE;
                                continue;
                            }
                            BlockPos bp = e.blockPosition();
                            if (!level.isOutsideBuildHeight(bp.getY()) && !lr.isSectionCompiledAndVisible(bp, fadeIn)) {
                                extractedStates[i] = null;
                                extractStatus[i] = EX_DONE;
                                continue;
                            }
                            if (CULLABLE_CLASS != null && CULLABLE_CLASS.isInstance(e)) {
                                if ((boolean) CULLABLE_IS_CULLED.invokeExact((Object) e)) {
                                    extractedPartials[i] = pt;
                                    extractStatus[i] = EX_SERIAL_VISIBLE;
                                    continue;
                                }
                                CULLABLE_SET_OUT_OF_CAMERA.invokeExact((Object) e, false);
                            }
                            // Check intra-tick light cache warmness: only extract on worker if light is cached (0 locks, 0 races!)
                            double px = Mth.lerp(pt, e.xo, e.getX());
                            double py = Mth.lerp(pt, e.yo, e.getY()) + e.getEyeHeight();
                            double pz = Mth.lerp(pt, e.zo, e.getZ());
                            long lpos = BlockPos.asLong(Mth.floor(px), Mth.floor(py), Mth.floor(pz));
                            EntityLightHolder lh = (EntityLightHolder) e;
                            if (lh.allotrope$lightTick() != gameTime
                                    || lh.allotrope$lightEpoch() != lightEpoch
                                    || lh.allotrope$lightPos() != lpos
                                    || lh.allotrope$lightFire() != e.isOnFire()) {
                                extractedPartials[i] = pt;
                                extractStatus[i] = EX_SERIAL_VISIBLE;
                                continue;
                            }
                            extractedStates[i] = r.createRenderState(e, pt);
                            extractStatus[i] = EX_DONE;
                        } catch (Throwable t) {
                            Allotrope.LOG.debug("[parallel_entities] extract fallback on {}", e.getType(), t);
                            extractStatus[i] = EX_SERIAL;
                        }
                    }
                } finally {
                    COMPLETED_CHUNKS.incrementAndGet();
                }
            }
        }

        void runSubmit(long frame, int expectedGen) {
            int total = submitCount;
            int cSize = currentChunkSize;
            int firstLane = currentFirstHomeLane;
            int activeLanes = currentActiveLanes;

            while (GENERATION.get() == expectedGen) {
                int chunk = claimChunk(this.id, expectedGen, firstLane, activeLanes);
                if (chunk < 0) break;
                int start = chunk * cSize;
                int end = Math.min(start + cSize, total);
                try {
                    runSubmitRange(frame, start, end);
                } finally {
                    COMPLETED_CHUNKS.incrementAndGet();
                }
            }
        }

        @SuppressWarnings("unchecked")
        private void runSubmitRange(long frame, int start, int end) {
            EntityRenderState[] states = submitStateArray;
            CameraRenderState camState = submitCameraState;
            double camX = submitCamX, camY = submitCamY, camZ = submitCamZ;
            boolean deferred = deferredMode;
            for (int i = start; i < end; i++) {
                EntityRenderState s = states[i];
                if (s == null) {
                    submitStatus[i] = SUB_DEFERRED_SKIP;
                    continue;
                }
                if (deferred) {
                    if (!isDeferredEligibleState(s)) {
                        submitStatus[i] = SUB_DEFERRED_SKIP;
                        continue;
                    }
                } else if (!(s instanceof LivingEntityRenderState)
                        || s instanceof AvatarRenderState
                        || s.displayFireAnimation
                        || s.nameTag != null
                        || s.leashStates != null
                        || s.outlineColor != 0) {
                    submitStatus[i] = SUB_SERIAL;
                    continue;
                }
                EntityRenderer<?, EntityRenderState> r =
                        (EntityRenderer<?, EntityRenderState>) auditedRendererFor(s.entityType);
                if (r == null) {
                    submitStatus[i] = SUB_SERIAL;
                    continue;
                }
                try {
                    Vec3 off = deferred ? Vec3.ZERO : r.getRenderOffset(s);
                    if (!deferred) {
                        submitShadowOffset[i] = off;
                    }
                    poseStack.pushPose();
                    poseStack.translate(s.x - camX + off.x, s.y - camY + off.y, s.z - camZ + off.z);
                    recorder.beginEntity(frame);
                    r.submit(s, poseStack, recorder, camState);
                    poseStack.popPose();
                    if (recorder.failed) {
                        recorder.rollback();
                        if (deferred) {
                            blacklistDeferredType(s.entityType);
                        }
                        submitStatus[i] = SUB_SERIAL;
                    } else {
                        submitStatus[i] = SUB_PRECOMPUTED;
                    }
                } catch (Throwable t) {
                    while (!poseStack.isEmpty()) {
                        poseStack.popPose();
                    }
                    recorder.rollback();
                    if (deferred) {
                        blacklistDeferredType(s.entityType);
                    }
                    submitStatus[i] = SUB_SERIAL;
                    Allotrope.LOG.debug("[parallel_entities] submit fallback on {}", s.entityType, t);
                }
            }
        }
    }

    /** Lightweight SubmitNodeCollector emitting 112B cuboids directly into contiguous per-RenderType lane buckets. */
    private static final class WorkerRecorder implements SubmitNodeCollector {
        final Lane lane;
        int currentOrder;
        long currentFrame;
        boolean failed;
        // O(1) per-entity rollback state (up to 8 distinct (order, RenderType) layers per entity)
        final LaneBucket[] touched = new LaneBucket[8];
        final int[] savedPos = new int[8];
        final int[] savedBoxes = new int[8];
        int touchedCount;

        WorkerRecorder(Lane lane) {
            this.lane = lane;
        }

        void beginEntity(long frame) {
            this.currentOrder = 0;
            this.currentFrame = frame;
            this.failed = false;
            this.touchedCount = 0;
        }

        void rollback() {
            for (int i = 0; i < touchedCount; i++) {
                LaneBucket b = touched[i];
                b.bufPos = savedPos[i];
                b.boxes = savedBoxes[i];
                touched[i] = null;
            }
            touchedCount = 0;
        }

        private boolean recordTouched(LaneBucket b) {
            for (int i = 0; i < touchedCount; i++) {
                if (touched[i] == b) return true;
            }
            if (touchedCount >= touched.length) {
                return false;
            }
            touched[touchedCount] = b;
            savedPos[touchedCount] = b.bufPos;
            savedBoxes[touchedCount] = b.boxes;
            touchedCount++;
            return true;
        }

        @Override
        public OrderedSubmitNodeCollector order(int order) {
            this.currentOrder = order;
            return this;
        }

        @Override
        @SuppressWarnings("unchecked")
        public <S> void submitModel(
                Model<? super S> model, S state, PoseStack poseStack, RenderType renderType,
                int lightCoords, int overlayCoords, int tintedColor, UvMapping uvMapping, int outlineColor
        ) {
            if (failed) return;
            int ord = currentOrder;
            if (ord < 0 || ord >= DeferredPrecomputedToken.MAX_ORDERS
                    || uvMapping != null || outlineColor != 0 || !(state instanceof LivingEntityRenderState)
                    || renderType.isOutline() || renderType.sortOnUpload() || renderType.hasBlending()) {
                failed = true;
                return;
            }
            CubePipeline pipeline = CubePipeline.forPipeline(renderType.nonOitPipeline);
            if (pipeline == null) {
                failed = true;
                return;
            }
            CubeModel cm = ((CubeModel.Holder) model).allotrope$boxes();
            if (cm == CubeModel.UNSUPPORTED) {
                failed = true;
                return;
            }
            LaneBucket bucket = lane.bucketFor(ord, renderType, pipeline, model);
            if (!recordTouched(bucket)) {
                failed = true;
                return;
            }
            int maxBytes = cm.maxBoxes() * STRIDE;
            bucket.ensureBuffer(bucket.bufPos + maxBytes);
            LaneCache lc = lane.modelCaches.get(model);
            if (lc == null) {
                lc = new LaneCache();
                lane.modelCaches.put(model, lc);
            }
            lc.beginFrame(currentFrame);
            model.setupAnim(state);
            int emitted = lc.emitOrReplay(
                    model, cm, renderType, poseStack.last(),
                    tintedColor, overlayCoords, lightCoords,
                    bucket.bufPtr + bucket.bufPos, bucket.bufPtr + bucket.bufCap,
                    lane.m4, lane.m3, lane.quat);
            bucket.bufPos += emitted * STRIDE;
            bucket.boxes += emitted;
            currentOrder = 0;
        }

        // Any other submit type cleanly triggers serial fallback for this entity
        @Override public void submitShadow(PoseStack p, float r, List<EntityRenderState.ShadowPiece> s) { failed = true; }
        @Override public void submitNameTag(PoseStack p, Vec3 a, int y, Component t, boolean s, int l, CameraRenderState c) { failed = true; }
        @Override public void submitText(PoseStack p, float x, float y, FormattedCharSequence t, boolean s, net.minecraft.client.gui.Font.DisplayMode m, int l, int c, int bg, int o) { failed = true; }
        @Override public void submitTextBackground(PoseStack p, float x1, float y1, float x2, float y2, int bg, net.minecraft.client.gui.Font.DisplayMode m, int l) { failed = true; }
        @Override public void submitFlame(PoseStack p, EntityRenderState s, Quaternionf r) { failed = true; }
        @Override public void submitLeash(PoseStack p, EntityRenderState.LeashState s) { failed = true; }
        @Override public <S> void submitCrumblingOverlay(Model<? super S> m, S s, PoseStack p, RenderType rt, int l, int o, int t, ModelFeatureRenderer.CrumblingOverlay c) { failed = true; }
        @Override public void submitMovingBlock(PoseStack p, MovingBlockRenderState s, int l) { failed = true; }
        @Override public void submitBlockModel(PoseStack p, RenderType rt, List<BlockStateModelPart> parts, int[] t, int l, int o, int oc) { failed = true; }
        @Override public void submitBreakingBlockModel(PoseStack p, List<BlockStateModelPart> parts, int l, boolean b) { failed = true; }
        @Override public void submitShapeOutline(PoseStack p, VoxelShape s, RenderType rt, int c, float w, boolean d) { failed = true; }
        @Override public void submitItem(PoseStack p, net.minecraft.world.item.ItemDisplayContext ctx, int l, int o, int oc, int[] t, ItemQuads q, ItemStackRenderState.FoilType f) { failed = true; }
        @Override public void submitCustomGeometry(PoseStack p, RenderType rt, CustomGeometryRenderer r) { failed = true; }
        @Override public void submitQuadParticleGroup(QuadParticleRenderState s) { failed = true; }
        @Override public void submitGizmoPrimitives(DrawableGizmoPrimitives.Group g, CameraRenderState c, boolean d) { failed = true; }
    }

    /** Per-lane, per-model off-heap 112-byte cuboid instance cache. */
    private static final class LaneCache {
        private static final boolean CACHE_ON = !Boolean.getBoolean("allotrope.cube_cache.off");
        private static final int MAX_ENTRIES = 4096;
        private static final long MAX_BYTES = 8L * 1024 * 1024;
        private static final int EVICT_FRAMES = 120;
        private static final int SEEN_MASK = (1 << 13) - 1;

        private Entry[] table = new Entry[256];
        private int size;
        private long bytesCached;
        private long frame = 1;
        private long lastEvictFrame;
        private int[] key = new int[256];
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
