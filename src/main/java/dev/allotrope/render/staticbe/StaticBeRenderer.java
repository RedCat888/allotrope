package dev.allotrope.render.staticbe;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.GpuFence;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.IndexType;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.allotrope.Modules;
import dev.allotrope.Allotrope;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.SortedSet;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.DynamicGpuData;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.rendertype.LayeringTransform;
import net.minecraft.client.renderer.rendertype.PreparedRenderType;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.TextureTransform;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.BlockDestructionProgress;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;

/**
 * GPU-resident static block-entity cache and renderer.
 *
 * <p>Static block entities (closed chests, closed shulker boxes, idle decorated pots, stationary bells, static skulls,
 * lecterns, copper golem statues, and static sign text) are captured once per 16x16x16 chunk section using the exact
 * vanilla {@code BlockEntityRenderer} into section-local coordinates and uploaded to a persistent {@link GpuBuffer}.
 * On subsequent frames, cached sections are skipped during block-entity extraction (zero per-BE light lookup, render
 * state extraction, EntityCulling hook, model replay, or staged vertex upload) and drawn directly in the solid feature
 * pass using {@code DynamicTransforms.ModelOffset} and a per-vertex {@code BlockCenter} view-distance clip matching
 * vanilla's {@code BlockEntityRenderer.shouldRender}.
 *
 * <p>Sections are invalidated immediately on block/light/chunk/BE-data/breaking/animation transitions and rebuilt
 * lazily on demand, falling back cleanly to vanilla for animating or unsupported block entities.
 */
public final class StaticBeRenderer {
    public static final boolean STATS = Boolean.getBoolean("allotrope.static_be.stats");
    private static final int MAX_BUILDS_PER_FRAME = 16;
    private static final long BUILD_BUDGET_NS = 4_000_000L;
    private static final int EVICT_UNUSED_FRAMES = 1200;
    private static final int EVICT_THRESHOLD = 1024;

    private static final Vector4f WHITE = new Vector4f(1.0F, 1.0F, 1.0F, 1.0F);
    private static final Matrix4f IDENTITY = new Matrix4f();

    /** Runtime switch (toggled by {@code Shots.allotrope$ab} for same-tick A/B visual parity). */
    public static boolean enabled = true;
    private static boolean pipelineFailed;

    private static final Long2ObjectOpenHashMap<SectionEntry> SECTIONS = new Long2ObjectOpenHashMap<>();
    private static final ArrayList<SectionEntry> VISIBLE_ENTRIES = new ArrayList<>();
    private static final ArrayList<GpuBuffer> RETIRED_THIS_FRAME = new ArrayList<>();
    private static final ArrayList<PendingRecycle> PENDING_CLOSE = new ArrayList<>();

    private static final IdentityHashMap<RenderType, RenderTypeBatch> BATCH_MAP = new IdentityHashMap<>();
    private static final ArrayList<RenderTypeBatch> ACTIVE_BATCHES = new ArrayList<>();
    private static final ArrayList<DynamicGpuData.Transform> PENDING_TRANSFORMS = new ArrayList<>();
    private static final ArrayList<DrawCall> PENDING_TRANSFORM_TARGETS = new ArrayList<>();

    private static @Nullable StaticBeSupport support;
    private static int frame;

    // Per-frame extraction context (Render thread only)
    private static double extractCamX, extractCamY, extractCamZ;
    private static @Nullable ClientLevel extractLevel;
    private static @Nullable BlockEntityRenderDispatcher extractDispatcher;
    private static @Nullable Long2ObjectMap<SortedSet<BlockDestructionProgress>> extractDestruction;
    private static long extractGameTime;
    private static boolean extractTextFiltered;
    private static int buildsThisFrame;
    private static long buildNanosThisFrame;

    // Diagnostics
    public static long statSectionHits, statSectionRebuilds, statSectionsCulledByDist, statDrawsIssued, statStaticBesDrawn;

    static final class SectionDraw {
        final RenderType renderType;
        final StaticBePipelines.StaticPipelineInfo info;
        final GpuBufferSlice vertexBufferSlice;
        final int indexCount;
        final int drawPriority;
        final @Nullable GpuTextureView expectedTextView;

        SectionDraw(
                RenderType renderType,
                StaticBePipelines.StaticPipelineInfo info,
                GpuBufferSlice vertexBufferSlice,
                int indexCount,
                int drawPriority,
                @Nullable GpuTextureView expectedTextView
        ) {
            this.renderType = renderType;
            this.info = info;
            this.vertexBufferSlice = vertexBufferSlice;
            this.indexCount = indexCount;
            this.drawPriority = drawPriority;
            this.expectedTextView = expectedTextView;
        }
    }

    static final class SectionEntry {
        final long sectionKey;
        final Object sourceRef;
        final int originX, originY, originZ;
        final double minX, minY, minZ, maxX, maxY, maxZ;
        final double maxViewDistSq;
        final @Nullable GpuBuffer gpuBuffer;
        final SectionDraw[] draws;
        final BlockEntity @Nullable [] dynamicArray;
        final @Nullable List<BlockEntity> dynamicList;
        final TextureAtlasSprite @Nullable [] animatedSprites;
        final boolean hasCrossBorderDoubleChest;
        final long earliestAnimExpiryTick;
        final boolean hasText;
        final boolean textFiltered;
        final int staticCount;
        boolean dirty;
        int lastUsedFrame;

        SectionEntry(
                long sectionKey,
                Object sourceRef,
                int originX, int originY, int originZ,
                double minX, double minY, double minZ,
                double maxX, double maxY, double maxZ,
                double maxViewDistSq,
                @Nullable GpuBuffer gpuBuffer,
                SectionDraw[] draws,
                BlockEntity @Nullable [] dynamicArray,
                @Nullable List<BlockEntity> dynamicList,
                TextureAtlasSprite @Nullable [] animatedSprites,
                boolean hasCrossBorderDoubleChest,
                long earliestAnimExpiryTick,
                boolean hasText,
                boolean textFiltered,
                int staticCount
        ) {
            this.sectionKey = sectionKey;
            this.sourceRef = sourceRef;
            this.originX = originX;
            this.originY = originY;
            this.originZ = originZ;
            this.minX = minX;
            this.minY = minY;
            this.minZ = minZ;
            this.maxX = maxX;
            this.maxY = maxY;
            this.maxZ = maxZ;
            this.maxViewDistSq = maxViewDistSq;
            this.gpuBuffer = gpuBuffer;
            this.draws = draws;
            this.dynamicArray = dynamicArray;
            this.dynamicList = dynamicList;
            this.animatedSprites = animatedSprites;
            this.hasCrossBorderDoubleChest = hasCrossBorderDoubleChest;
            this.earliestAnimExpiryTick = earliestAnimExpiryTick;
            this.hasText = hasText;
            this.textFiltered = textFiltered;
            this.staticCount = staticCount;
        }

        boolean isWithinDistance(double cx, double cy, double cz) {
            if (draws.length == 0) {
                return false;
            }
            double dx = cx < minX ? minX - cx : (cx > maxX ? cx - maxX : 0.0);
            double dy = cy < minY ? minY - cy : (cy > maxY ? cy - maxY : 0.0);
            double dz = cz < minZ ? minZ - cz : (cz > maxZ ? cz - maxZ : 0.0);
            return dx * dx + dy * dy + dz * dz < maxViewDistSq;
        }

        boolean verifyTextTextures(TextureManager textureManager) {
            if (!hasText) {
                return true;
            }
            for (SectionDraw d : draws) {
                if (d.expectedTextView != null) {
                    RenderSetup.TextureBinding binding = d.renderType.state.textures.get("Sampler0");
                    if (binding == null || textureManager.getTexture(binding.location()).textureView() != d.expectedTextView) {
                        return false;
                    }
                }
            }
            return true;
        }
    }

    private static final class DrawCall {
        GpuBufferSlice dynamicTransforms;
        GpuBufferSlice vertexBufferSlice;
        int indexCount;
        int transformIndex;
    }

    private static final class RenderTypeBatch {
        final RenderType renderType;
        final StaticBePipelines.StaticPipelineInfo info;
        final int drawPriority;
        List<PreparedRenderType.Texture> textures = List.of();
        final ArrayList<DrawCall> calls = new ArrayList<>();
        int callCount;

        RenderTypeBatch(RenderType renderType, StaticBePipelines.StaticPipelineInfo info, int drawPriority) {
            this.renderType = renderType;
            this.info = info;
            this.drawPriority = drawPriority;
        }

        void reset() {
            callCount = 0;
            textures = List.of();
        }

        DrawCall addCall(int transformIndex, GpuBufferSlice vertexBufferSlice, int indexCount) {
            DrawCall call;
            if (callCount < calls.size()) {
                call = calls.get(callCount);
            } else {
                call = new DrawCall();
                calls.add(call);
            }
            call.transformIndex = transformIndex;
            call.dynamicTransforms = null;
            call.vertexBufferSlice = vertexBufferSlice;
            call.indexCount = indexCount;
            callCount++;
            return call;
        }
    }

    private record PendingRecycle(List<GpuBuffer> buffers, GpuFence fence) {
        boolean tryClose() {
            if (fence.awaitCompletion(0L)) {
                fence.close();
                for (GpuBuffer b : buffers) {
                    if (!b.isClosed()) {
                        b.close();
                    }
                }
                return true;
            }
            return false;
        }

        void closeNow() {
            fence.close();
            for (GpuBuffer b : buffers) {
                if (!b.isClosed()) {
                    b.close();
                }
            }
        }
    }

    private StaticBeRenderer() {
    }

    public static boolean isActive() {
        return enabled && !pipelineFailed;
    }

    public static void beginExtract(
            Vec3 cameraPos,
            @Nullable ClientLevel level,
            @Nullable BlockEntityRenderDispatcher dispatcher,
            @Nullable Long2ObjectMap<SortedSet<BlockDestructionProgress>> destructionProgress
    ) {
        VISIBLE_ENTRIES.clear();
        ACTIVE_BATCHES.clear();
        if (!isActive() || level == null || dispatcher == null) {
            extractLevel = null;
            extractDispatcher = null;
            return;
        }
        extractCamX = cameraPos.x();
        extractCamY = cameraPos.y();
        extractCamZ = cameraPos.z();
        extractLevel = level;
        extractDispatcher = dispatcher;
        extractDestruction = destructionProgress;
        extractGameTime = level.getGameTime();
        extractTextFiltered = Minecraft.getInstance().isTextFilteringEnabled();
        buildsThisFrame = 0;
        buildNanosThisFrame = 0L;
    }

    /** Sodium path: called per visible section with culled block entities. Returns remaining dynamic BEs or null. */
    public static BlockEntity @Nullable [] visitSodiumSection(BlockEntity[] all) {
        if (!isActive() || extractLevel == null || extractDispatcher == null || all.length == 0) {
            return all;
        }
        SectionEntry entry = resolveSection(all, all, null);
        if (entry == null) {
            return all; // over per-frame build budget; render via vanilla path this frame
        }
        return entry.dynamicArray;
    }

    /** Vanilla path: called per visible section after fade-in visibility check. Returns iterator of remaining dynamic BEs. */
    public static Iterator<BlockEntity> visitVanillaSection(List<BlockEntity> all) {
        if (!isActive() || extractLevel == null || extractDispatcher == null || all.isEmpty()) {
            return all.iterator();
        }
        SectionEntry entry = resolveSection(all, null, all);
        if (entry == null) {
            return all.iterator();
        }
        return entry.dynamicList == null ? Collections.emptyIterator() : entry.dynamicList.iterator();
    }

    private static @Nullable SectionEntry resolveSection(
            Object sourceRef,
            BlockEntity @Nullable [] arraySource,
            @Nullable List<BlockEntity> listSource
    ) {
        BlockEntity first = arraySource != null ? arraySource[0] : listSource.get(0);
        if (first == null) {
            return null;
        }
        long sectionKey = SectionPos.asLong(first.getBlockPos());
        SectionEntry entry = SECTIONS.get(sectionKey);

        boolean needsBuild = entry == null
                || entry.dirty
                || entry.sourceRef != sourceRef
                || extractGameTime >= entry.earliestAnimExpiryTick
                || (entry.hasText && (entry.textFiltered != extractTextFiltered
                        || !entry.verifyTextTextures(Minecraft.getInstance().getTextureManager())));

        if (needsBuild) {
            if (buildsThisFrame >= MAX_BUILDS_PER_FRAME || (buildsThisFrame > 0 && buildNanosThisFrame >= BUILD_BUDGET_NS)) {
                return null;
            }
            long t0 = System.nanoTime();
            if (support == null) {
                support = new StaticBeSupport();
            }
            SectionEntry rebuilt = support.buildSection(
                    sectionKey,
                    sourceRef,
                    arraySource,
                    listSource,
                    extractLevel,
                    extractDispatcher,
                    extractDestruction,
                    extractTextFiltered,
                    RenderSystem.getDevice(),
                    Minecraft.getInstance().getTextureManager()
            );
            buildNanosThisFrame += System.nanoTime() - t0;
            buildsThisFrame++;
            if (STATS) {
                statSectionRebuilds++;
            }
            if (entry != null && entry.gpuBuffer != null) {
                RETIRED_THIS_FRAME.add(entry.gpuBuffer);
            }
            SECTIONS.put(sectionKey, rebuilt);
            entry = rebuilt;
        } else if (STATS) {
            statSectionHits++;
        }

        entry.lastUsedFrame = frame;
        if (entry.draws.length > 0) {
            if (entry.isWithinDistance(extractCamX, extractCamY, extractCamZ)) {
                VISIBLE_ENTRIES.add(entry);
                if (entry.animatedSprites != null && Modules.SODIUM) {
                    SodiumSpriteHelper.markActive(entry.animatedSprites);
                }
            } else if (STATS) {
                statSectionsCulledByDist++;
            }
        }
        return entry;
    }

    /**
     * Called once per frame in {@code LevelRenderer.render} after {@code FeatureRenderDispatcher.prepareFrame}, while
     * {@code RenderSystem.getModelViewStack()} holds {@code cameraState.viewRotationMatrix}. Writes per-section
     * {@code DynamicTransforms} UBO slices and requests sequential quad indices before {@code executeFrameGraph}.
     */
    public static void prepareDraws(CameraRenderState cameraState) {
        ACTIVE_BATCHES.clear();
        if (!isActive() || VISIBLE_ENTRIES.isEmpty()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        TextureManager textureManager = mc.getTextureManager();
        var samplerCache = RenderSystem.getSamplerCache();
        GpuTextureView overlayView = mc.gameRenderer.overlayTexture().getTextureView();
        GpuTextureView lightmapView = mc.gameRenderer.lightmap();
        var dynamicUniforms = RenderSystem.getDynamicUniforms();

        Vec3 camPos = cameraState.pos;
        double camX = camPos.x();
        double camY = camPos.y();
        double camZ = camPos.z();
        Matrix4f baseMv = RenderSystem.getModelViewMatrixCopy();

        PENDING_TRANSFORMS.clear();
        PENDING_TRANSFORM_TARGETS.clear();

        int maxIndexCount = 0;
        for (int i = 0, n = VISIBLE_ENTRIES.size(); i < n; i++) {
            SectionEntry entry = VISIBLE_ENTRIES.get(i);
            Vector3f offset = new Vector3f(
                    (float) (entry.originX - camX),
                    (float) (entry.originY - camY),
                    (float) (entry.originZ - camZ)
            );
            int defaultTransformIdx = -1;

            SectionDraw[] draws = entry.draws;
            for (int j = 0; j < draws.length; j++) {
                SectionDraw draw = draws[j];
                RenderType rt = draw.renderType;
                RenderTypeBatch batch = BATCH_MAP.get(rt);
                if (batch == null) {
                    batch = new RenderTypeBatch(rt, draw.info, draw.drawPriority);
                    BATCH_MAP.put(rt, batch);
                }
                if (batch.callCount == 0) {
                    batch.textures = rt.state.prepareTextures(textureManager, samplerCache, overlayView, lightmapView);
                    ACTIVE_BATCHES.add(batch);
                }

                int transformIdx;
                Consumer<Matrix4f> layerMod = rt.state.layeringTransform.getModifier();
                TextureTransform texTransform = rt.state.textureTransform;
                if (layerMod == null && texTransform == TextureTransform.DEFAULT_TEXTURING) {
                    if (defaultTransformIdx < 0) {
                        defaultTransformIdx = PENDING_TRANSFORMS.size();
                        PENDING_TRANSFORMS.add(new DynamicGpuData.Transform(baseMv, WHITE, offset, IDENTITY));
                    }
                    transformIdx = defaultTransformIdx;
                } else {
                    Matrix4f mv = new Matrix4f(baseMv);
                    if (layerMod != null) {
                        layerMod.accept(mv);
                    }
                    transformIdx = PENDING_TRANSFORMS.size();
                    PENDING_TRANSFORMS.add(new DynamicGpuData.Transform(mv, WHITE, offset, texTransform.createMatrix()));
                }

                DrawCall call = batch.addCall(transformIdx, draw.vertexBufferSlice, draw.indexCount);
                PENDING_TRANSFORM_TARGETS.add(call);
                if (draw.indexCount > maxIndexCount) {
                    maxIndexCount = draw.indexCount;
                }
            }
            if (STATS) {
                statStaticBesDrawn += entry.staticCount;
            }
        }

        if (!PENDING_TRANSFORMS.isEmpty()) {
            // Single batched UBO map/write for all visible sections (and avoids DynamicGpuDataStorageMapped.lastData aliasing).
            GpuBufferSlice[] slices = dynamicUniforms.writeTransforms(PENDING_TRANSFORMS.toArray(new DynamicGpuData.Transform[0]));
            for (int i = 0, n = PENDING_TRANSFORM_TARGETS.size(); i < n; i++) {
                DrawCall call = PENDING_TRANSFORM_TARGETS.get(i);
                call.dynamicTransforms = slices[call.transformIndex];
            }
            PENDING_TRANSFORMS.clear();
            PENDING_TRANSFORM_TARGETS.clear();
        }

        if (ACTIVE_BATCHES.size() > 1) {
            ACTIVE_BATCHES.sort((a, b) -> Integer.compare(a.drawPriority, b.drawPriority));
        }
        if (maxIndexCount > 0) {
            RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS).requestIndexCount(maxIndexCount);
        }
    }

    /** Executes all prepared static BE draws inside {@code LevelRenderer.executeSolid}. */
    public static void executeSolid(RenderPass renderPass) {
        if (!isActive() || ACTIVE_BATCHES.isEmpty()) {
            return;
        }
        RenderSystem.AutoStorageIndexBuffer autoIndices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
        GpuBuffer indexBuffer = autoIndices.getBuffer();
        if (indexBuffer == null) {
            return;
        }
        IndexType indexType = autoIndices.type();

        for (int i = 0, bn = ACTIVE_BATCHES.size(); i < bn; i++) {
            RenderTypeBatch batch = ACTIVE_BATCHES.get(i);
            CompiledRenderPipeline compiled = RenderSystem.getCompiledPipelineNullable(batch.info.staticPipeline(), renderPass.activeSubpass());
            if (compiled == null) {
                Allotrope.LOG.error("[static_be] failed to compile pipeline {}; disabling static_be", batch.info.staticPipeline().getLocation());
                pipelineFailed = true;
                return;
            }
            renderPass.pushDebugGroup(() -> "Allotrope Static BE " + batch.renderType);
            renderPass.setPipeline(compiled);
            RenderSystem.bindDefaultUniforms(renderPass);
            List<PreparedRenderType.Texture> textures = batch.textures;
            for (int t = 0, tn = textures.size(); t < tn; t++) {
                PreparedRenderType.Texture tex = textures.get(t);
                renderPass.setUniform(tex.name(), tex.textureView(), tex.sampler());
            }
            renderPass.setIndexBuffer(indexBuffer, indexType);

            ArrayList<DrawCall> calls = batch.calls;
            int callCount = batch.callCount;
            for (int c = 0; c < callCount; c++) {
                DrawCall call = calls.get(c);
                renderPass.setUniform("DynamicTransforms", call.dynamicTransforms);
                renderPass.setVertexBuffer(0, call.vertexBufferSlice);
                renderPass.drawIndexed(call.indexCount, 1, 0, 0, 0);
            }
            if (STATS) {
                statDrawsIssued += callCount;
            }
            renderPass.popDebugGroup();
            batch.reset();
        }
        ACTIVE_BATCHES.clear();
    }

    /** Called once per frame after {@code executeFrameGraph}: retires old GPU buffers safely via fence and evicts stale sections. */
    public static void endFrame() {
        frame++;
        // Reset any active batches in case executeSolid did not run (e.g. minimized/skipped pass)
        for (int i = 0, n = ACTIVE_BATCHES.size(); i < n; i++) {
            ACTIVE_BATCHES.get(i).reset();
        }
        ACTIVE_BATCHES.clear();
        VISIBLE_ENTRIES.clear();

        if (!RETIRED_THIS_FRAME.isEmpty()) {
            GpuFence fence = RenderSystem.getDevice().createCommandEncoder().createFence();
            PENDING_CLOSE.add(new PendingRecycle(List.copyOf(RETIRED_THIS_FRAME), fence));
            RETIRED_THIS_FRAME.clear();
        }
        if (!PENDING_CLOSE.isEmpty()) {
            PENDING_CLOSE.removeIf(PendingRecycle::tryClose);
        }

        if ((frame & 255) == 0 && SECTIONS.size() > EVICT_THRESHOLD) {
            ObjectIterator<Long2ObjectMap.Entry<SectionEntry>> it = SECTIONS.long2ObjectEntrySet().fastIterator();
            while (it.hasNext()) {
                SectionEntry e = it.next().getValue();
                if (frame - e.lastUsedFrame > EVICT_UNUSED_FRAMES) {
                    it.remove();
                    if (e.gpuBuffer != null) {
                        RETIRED_THIS_FRAME.add(e.gpuBuffer);
                    }
                }
            }
        }

        if (STATS && (frame % 2400) == 0) {
            Allotrope.LOG.info("[static_be] sections={} hits={} rebuilds={} distCulled={} draws={} staticBesDrawn={} pendingClose={}",
                    SECTIONS.size(), statSectionHits, statSectionRebuilds, statSectionsCulledByDist,
                    statDrawsIssued, statStaticBesDrawn, PENDING_CLOSE.size());
        }
    }

    // ---- Invalidation API (Render thread only) ----

    public static void markBlockDirty(BlockPos pos) {
        if (!RenderSystem.isOnRenderThread()) {
            return;
        }
        markSectionDirty(
                SectionPos.blockToSectionCoord(pos.getX()),
                SectionPos.blockToSectionCoord(pos.getY()),
                SectionPos.blockToSectionCoord(pos.getZ())
        );
    }

    public static void markSectionDirty(int sx, int sy, int sz) {
        if (SECTIONS.isEmpty() || !RenderSystem.isOnRenderThread()) {
            return;
        }
        markOneDirty(SectionPos.asLong(sx, sy, sz));
        // Double chests straddling a section border share combined brightness and openness across sections.
        markNeighborIfCrossBorder(SectionPos.asLong(sx - 1, sy, sz));
        markNeighborIfCrossBorder(SectionPos.asLong(sx + 1, sy, sz));
        markNeighborIfCrossBorder(SectionPos.asLong(sx, sy, sz - 1));
        markNeighborIfCrossBorder(SectionPos.asLong(sx, sy, sz + 1));
    }

    private static void markOneDirty(long key) {
        SectionEntry e = SECTIONS.get(key);
        if (e != null) {
            e.dirty = true;
        }
    }

    private static void markNeighborIfCrossBorder(long key) {
        SectionEntry e = SECTIONS.get(key);
        if (e != null && e.hasCrossBorderDoubleChest) {
            e.dirty = true;
        }
    }

    public static void unloadChunk(int chunkX, int chunkZ, int minSectionY, int maxSectionY) {
        if (SECTIONS.isEmpty() || !RenderSystem.isOnRenderThread()) {
            return;
        }
        for (int sy = minSectionY; sy <= maxSectionY; sy++) {
            SectionEntry removed = SECTIONS.remove(SectionPos.asLong(chunkX, sy, chunkZ));
            if (removed != null && removed.gpuBuffer != null) {
                RETIRED_THIS_FRAME.add(removed.gpuBuffer);
            }
        }
    }

    /** Clears all cached section entries (level change, renderer reload, resource pack reload). */
    public static void clear() {
        if (!RenderSystem.isOnRenderThread()) {
            return;
        }
        VISIBLE_ENTRIES.clear();
        for (int i = 0, n = ACTIVE_BATCHES.size(); i < n; i++) {
            ACTIVE_BATCHES.get(i).reset();
        }
        ACTIVE_BATCHES.clear();
        ObjectIterator<Long2ObjectMap.Entry<SectionEntry>> it = SECTIONS.long2ObjectEntrySet().fastIterator();
        while (it.hasNext()) {
            SectionEntry e = it.next().getValue();
            if (e.gpuBuffer != null) {
                RETIRED_THIS_FRAME.add(e.gpuBuffer);
            }
        }
        SECTIONS.clear();
    }

    /** Releases all GPU & off-heap resources immediately on renderer close. */
    public static void close() {
        clear();
        for (GpuBuffer b : RETIRED_THIS_FRAME) {
            if (!b.isClosed()) {
                b.close();
            }
        }
        RETIRED_THIS_FRAME.clear();
        for (PendingRecycle p : PENDING_CLOSE) {
            p.closeNow();
        }
        PENDING_CLOSE.clear();
        BATCH_MAP.clear();
        if (support != null) {
            support.close();
            support = null;
        }
    }
}
