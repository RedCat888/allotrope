package dev.allotrope.render.staticbe;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.allotrope.Modules;
import dev.allotrope.Allotrope;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.SortedSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.font.TextRenderable;
import net.minecraft.client.model.Model;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.OrderedSubmitNodeCollector;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.block.MovingBlockRenderState;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.blockentity.BellRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.ChestRenderer;
import net.minecraft.client.renderer.blockentity.CopperGolemStatueBlockRenderer;
import net.minecraft.client.renderer.blockentity.DecoratedPotRenderer;
import net.minecraft.client.renderer.blockentity.HangingSignRenderer;
import net.minecraft.client.renderer.blockentity.LecternRenderer;
import net.minecraft.client.renderer.blockentity.ShulkerBoxRenderer;
import net.minecraft.client.renderer.blockentity.SkullBlockRenderer;
import net.minecraft.client.renderer.blockentity.StandingSignRenderer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.blockentity.state.SignRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.gizmos.DrawableGizmoPrimitives;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.QuadParticleRenderState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.texture.UvMapping;
import net.minecraft.client.resources.model.geometry.ItemQuads;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.BlockDestructionProgress;
import net.minecraft.util.ARGB;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.LecternBlock;
import net.minecraft.world.level.block.entity.BellBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.ChestLidController;
import net.minecraft.world.level.block.entity.CopperGolemStatueBlockEntity;
import net.minecraft.world.level.block.entity.DecoratedPotBlockEntity;
import net.minecraft.world.level.block.entity.EnderChestBlockEntity;
import net.minecraft.world.level.block.entity.LecternBlockEntity;
import net.minecraft.world.level.block.entity.LidBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.level.block.entity.SignTextSlot;
import net.minecraft.world.level.block.entity.SkullBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryUtil;

/**
 * Classifies block entities in a chunk section as static/skip/dynamic and captures static geometry by driving the
 * vanilla {@link BlockEntityRenderer} into section-local packed vertex buffers.
 */
final class StaticBeSupport {
    private static final int BUCKET_ALIGN = 160; // lcm(40, 32): exact multiple of both entity and text vertex strides
    private static final StaticBeRenderer.SectionDraw[] EMPTY_DRAWS = new StaticBeRenderer.SectionDraw[0];

    private final ByteBufferBuilder scratch = new ByteBufferBuilder(65536);
    private final PoseStack poseStack = new PoseStack();
    private final CameraRenderState dummyCamera = new CameraRenderState();
    private final CapturingCollector collector = new CapturingCollector();
    private final List<BucketBuilder> buckets = new ArrayList<>();
    private final IdentityHashMap<RenderType, BucketBuilder> bucketByType = new IdentityHashMap<>();
    private final List<BlockEntity> dynamicScratch = new ArrayList<>();
    private final List<TextureAtlasSprite> animatedSpritesScratch = new ArrayList<>();
    private final IdentityHashMap<TextureAtlasSprite, Boolean> animatedSpritesSeen = new IdentityHashMap<>();
    private final IdentityHashMap<Class<?>, BlockEntityRenderState> reusableStates = new IdentityHashMap<>();

    private enum Status {
        SKIP,
        STATIC,
        DYNAMIC
    }

    private static final class BuildFlags {
        boolean hasCrossBorderDoubleChest;
        long earliestAnimExpiryTick = Long.MAX_VALUE;
        boolean hasText;

        void reset() {
            hasCrossBorderDoubleChest = false;
            earliestAnimExpiryTick = Long.MAX_VALUE;
            hasText = false;
        }
    }

    private final BuildFlags flags = new BuildFlags();

    /** Reusable off-heap accumulator for one RenderType within the section currently being built. */
    private static final class BucketBuilder {
        RenderType renderType;
        StaticBePipelines.StaticPipelineInfo info;
        long address;
        int capacity;
        int bytes;
        int vertices;
        int savedBytes;
        int savedVertices;
        int drawPriority; // 0 = entity, 1 = text normal (outline), 2 = text polygon offset

        void init(RenderType renderType, StaticBePipelines.StaticPipelineInfo info) {
            this.renderType = renderType;
            this.info = info;
            this.bytes = 0;
            this.vertices = 0;
            this.savedBytes = 0;
            this.savedVertices = 0;
            if (!info.isText()) {
                this.drawPriority = 0;
            } else {
                var depth = info.staticPipeline().getDepthStencilState();
                boolean polyOffset = depth != null && (depth.depthBiasScaleFactor() != 0.0F || depth.depthBiasConstant() != 0.0F);
                this.drawPriority = polyOffset ? 2 : 1;
            }
        }

        void mark() {
            this.savedBytes = this.bytes;
            this.savedVertices = this.vertices;
        }

        void rollback() {
            this.bytes = this.savedBytes;
            this.vertices = this.savedVertices;
        }

        void appendPacked(ByteBuffer src, int vertexCount, int baseStride, int packedCenter) {
            int packedStride = info.packedVertexSize();
            int addBytes = vertexCount * packedStride;
            ensureCapacity(bytes + addBytes);
            long srcAddr = MemoryUtil.memAddress(src);
            long dstAddr = address + bytes;
            if (baseStride == 36 && packedStride == 40) {
                for (int i = 0; i < vertexCount; i++, srcAddr += 36, dstAddr += 40) {
                    MemoryUtil.memPutLong(dstAddr, MemoryUtil.memGetLong(srcAddr));
                    MemoryUtil.memPutLong(dstAddr + 8, MemoryUtil.memGetLong(srcAddr + 8));
                    MemoryUtil.memPutLong(dstAddr + 16, MemoryUtil.memGetLong(srcAddr + 16));
                    MemoryUtil.memPutLong(dstAddr + 24, MemoryUtil.memGetLong(srcAddr + 24));
                    MemoryUtil.memPutInt(dstAddr + 32, MemoryUtil.memGetInt(srcAddr + 32));
                    MemoryUtil.memPutInt(dstAddr + 36, packedCenter);
                }
            } else if (baseStride == 28 && packedStride == 32) {
                for (int i = 0; i < vertexCount; i++, srcAddr += 28, dstAddr += 32) {
                    MemoryUtil.memPutLong(dstAddr, MemoryUtil.memGetLong(srcAddr));
                    MemoryUtil.memPutLong(dstAddr + 8, MemoryUtil.memGetLong(srcAddr + 8));
                    MemoryUtil.memPutLong(dstAddr + 16, MemoryUtil.memGetLong(srcAddr + 16));
                    MemoryUtil.memPutInt(dstAddr + 24, MemoryUtil.memGetInt(srcAddr + 24));
                    MemoryUtil.memPutInt(dstAddr + 28, packedCenter);
                }
            } else {
                for (int i = 0; i < vertexCount; i++, srcAddr += baseStride, dstAddr += packedStride) {
                    MemoryUtil.memCopy(srcAddr, dstAddr, baseStride);
                    MemoryUtil.memPutInt(dstAddr + baseStride, packedCenter);
                }
            }
            bytes += addBytes;
            vertices += vertexCount;
        }

        private void ensureCapacity(int need) {
            if (capacity >= need) {
                return;
            }
            int next = Math.max(4096, capacity == 0 ? 4096 : capacity * 2);
            while (next < need) {
                next *= 2;
            }
            address = address == 0 ? MemoryUtil.nmemAlloc(next) : MemoryUtil.nmemRealloc(address, next);
            capacity = next;
        }

        void free() {
            if (address != 0) {
                MemoryUtil.nmemFree(address);
                address = 0;
                capacity = 0;
            }
        }
    }

    private final List<BucketBuilder> bucketPool = new ArrayList<>();
    private int activeBucketCount;

    StaticBeRenderer.SectionEntry buildSection(
            long sectionKey,
            Object sourceRef,
            BlockEntity @Nullable [] arraySource,
            @Nullable List<BlockEntity> listSource,
            ClientLevel level,
            BlockEntityRenderDispatcher dispatcher,
            @Nullable Long2ObjectMap<SortedSet<BlockDestructionProgress>> destructionProgress,
            boolean textFiltered,
            GpuDevice device,
            TextureManager textureManager
    ) {
        int sx = SectionPos.x(sectionKey);
        int sy = SectionPos.y(sectionKey);
        int sz = SectionPos.z(sectionKey);
        int ox = sx << 4;
        int oy = sy << 4;
        int oz = sz << 4;

        activeBucketCount = 0;
        buckets.clear();
        bucketByType.clear();
        dynamicScratch.clear();
        animatedSpritesScratch.clear();
        animatedSpritesSeen.clear();
        flags.reset();

        int minLx = 15, minLy = 15, minLz = 15;
        int maxLx = 0, maxLy = 0, maxLz = 0;
        int maxViewDist = 0;
        int staticCount = 0;

        int count = arraySource != null ? arraySource.length : (listSource != null ? listSource.size() : 0);
        for (int i = 0; i < count; i++) {
            BlockEntity be = arraySource != null ? arraySource[i] : listSource.get(i);
            BlockEntityRenderer<?, ?> renderer = be == null ? null : dispatcher.getRenderer(be);
            Status status = classify(be, renderer, level, sectionKey, destructionProgress, textFiltered, flags);
            if (status == Status.SKIP) {
                continue;
            }
            if (status == Status.DYNAMIC) {
                dynamicScratch.add(be);
                continue;
            }
            // Status.STATIC: attempt capture
            BlockPos pos = be.getBlockPos();
            int lx = pos.getX() - ox;
            int ly = pos.getY() - oy;
            int lz = pos.getZ() - oz;
            if ((lx | ly | lz) < 0 || lx > 15 || ly > 15 || lz > 15) {
                // Defensive: BE outside its section's [0..15]^3
                dynamicScratch.add(be);
                continue;
            }
            int viewDist = renderer.getViewDistance();
            boolean ok = captureBlockEntity(renderer, be, lx, ly, lz, viewDist, textFiltered);
            if (!ok) {
                dynamicScratch.add(be);
            } else {
                staticCount++;
                if (lx < minLx) minLx = lx;
                if (ly < minLy) minLy = ly;
                if (lz < minLz) minLz = lz;
                if (lx > maxLx) maxLx = lx;
                if (ly > maxLy) maxLy = ly;
                if (lz > maxLz) maxLz = lz;
                if (viewDist > maxViewDist) maxViewDist = viewDist;
            }
        }

        // Compute total GPU buffer size and upload once
        int nonEmptyBuckets = 0;
        int totalBytes = 0;
        for (int i = 0; i < buckets.size(); i++) {
            BucketBuilder b = buckets.get(i);
            if (b.vertices > 0) {
                nonEmptyBuckets++;
                totalBytes = alignUp(totalBytes, BUCKET_ALIGN) + b.bytes;
            }
        }

        GpuBuffer gpuBuffer = null;
        StaticBeRenderer.SectionDraw[] draws = EMPTY_DRAWS;
        if (nonEmptyBuckets > 0 && totalBytes > 0) {
            ByteBuffer upload = MemoryUtil.memAlloc(totalBytes);
            try {
                // Sort text buckets so normal (outline) comes before polygon_offset (foreground)
                List<BucketBuilder> ordered = new ArrayList<>(nonEmptyBuckets);
                for (BucketBuilder b : buckets) {
                    if (b.vertices > 0) {
                        ordered.add(b);
                    }
                }
                ordered.sort((a, b) -> Integer.compare(a.drawPriority, b.drawPriority));

                draws = new StaticBeRenderer.SectionDraw[ordered.size()];
                long uploadBase = MemoryUtil.memAddress(upload);
                int[] offsets = new int[ordered.size()];
                int[] lengths = new int[ordered.size()];
                int cursor = 0;
                for (int i = 0; i < ordered.size(); i++) {
                    BucketBuilder b = ordered.get(i);
                    cursor = alignUp(cursor, BUCKET_ALIGN);
                    offsets[i] = cursor;
                    lengths[i] = b.bytes;
                    MemoryUtil.memCopy(b.address, uploadBase + cursor, b.bytes);
                    cursor += b.bytes;
                }
                upload.position(0).limit(totalBytes);
                gpuBuffer = device.createBuffer(() -> "Allotrope Static BE " + sx + "," + sy + "," + sz, GpuBuffer.USAGE_VERTEX, upload);
                for (int i = 0; i < ordered.size(); i++) {
                    BucketBuilder b = ordered.get(i);
                    int indexCount = (b.vertices / 4) * 6;
                    GpuBufferSlice slice = gpuBuffer.slice(offsets[i], lengths[i]);
                    GpuTextureView expectedTextView = null;
                    if (b.info.isText()) {
                        flags.hasText = true;
                        RenderSetup.TextureBinding sampler0 = b.renderType.state.textures.get("Sampler0");
                        if (sampler0 != null) {
                            expectedTextView = textureManager.getTexture(sampler0.location()).textureView();
                        }
                    }
                    draws[i] = new StaticBeRenderer.SectionDraw(b.renderType, b.info, slice, indexCount, b.drawPriority, expectedTextView);
                }
            } finally {
                MemoryUtil.memFree(upload);
            }
        }

        BlockEntity[] dynamicArr = dynamicScratch.isEmpty() ? null : dynamicScratch.toArray(new BlockEntity[0]);
        List<BlockEntity> dynamicList = dynamicArr == null ? null : List.of(dynamicArr);
        TextureAtlasSprite[] animatedSprites = animatedSpritesScratch.isEmpty()
                ? null : animatedSpritesScratch.toArray(new TextureAtlasSprite[0]);

        return new StaticBeRenderer.SectionEntry(
                sectionKey,
                sourceRef,
                ox, oy, oz,
                ox + minLx + 0.5, oy + minLy + 0.5, oz + minLz + 0.5,
                ox + maxLx + 0.5, oy + maxLy + 0.5, oz + maxLz + 0.5,
                (double) maxViewDist * maxViewDist,
                gpuBuffer,
                draws,
                dynamicArr,
                dynamicList,
                animatedSprites,
                flags.hasCrossBorderDoubleChest,
                flags.earliestAnimExpiryTick,
                flags.hasText,
                textFiltered,
                staticCount
        );
    }

    private Status classify(
            @Nullable BlockEntity be,
            @Nullable BlockEntityRenderer<?, ?> renderer,
            ClientLevel level,
            long sectionKey,
            @Nullable Long2ObjectMap<SortedSet<BlockDestructionProgress>> destructionProgress,
            boolean textFiltered,
            BuildFlags outFlags
    ) {
        if (be == null || be.isRemoved() || !be.hasLevel() || renderer == null) {
            return Status.SKIP;
        }
        if (renderer.shouldRenderOffScreen()) {
            // Handled via global block entity list; non-global section pass always skips these.
            return Status.SKIP;
        }
        BlockState state = be.getBlockState();
        if (!be.getType().isValid(state)) {
            return Status.SKIP;
        }
        if (destructionProgress != null && !destructionProgress.isEmpty()) {
            SortedSet<BlockDestructionProgress> prog = destructionProgress.get(be.getBlockPos().asLong());
            if (prog != null && !prog.isEmpty()) {
                return Status.DYNAMIC;
            }
        }
        int viewDist = renderer.getViewDistance();
        if (viewDist <= 0 || viewDist > 255) {
            return Status.DYNAMIC;
        }

        Class<?> rc = renderer.getClass();
        if (rc == ChestRenderer.class) {
            return isChestStatic(be, state, level, sectionKey, outFlags) ? Status.STATIC : Status.DYNAMIC;
        }
        if (rc == ShulkerBoxRenderer.class) {
            if (be instanceof ShulkerBoxBlockEntity sb) {
                return sb.isClosed() && sb.getProgress(0.0F) == 0.0F && sb.getProgress(1.0F) == 0.0F
                        ? Status.STATIC : Status.DYNAMIC;
            }
            return Status.DYNAMIC;
        }
        if (rc == DecoratedPotRenderer.class) {
            if (be instanceof DecoratedPotBlockEntity pot) {
                if (pot.lastWobbleStyle != null) {
                    long expiry = pot.wobbleStartedAtTick + pot.lastWobbleStyle.duration + 1L;
                    if (level.getGameTime() < expiry) {
                        if (expiry < outFlags.earliestAnimExpiryTick) {
                            outFlags.earliestAnimExpiryTick = expiry;
                        }
                        return Status.DYNAMIC;
                    }
                }
                return Status.STATIC;
            }
            return Status.DYNAMIC;
        }
        if (rc == BellRenderer.class) {
            return (be instanceof BellBlockEntity bell && !bell.shaking) ? Status.STATIC : Status.DYNAMIC;
        }
        if (rc == SkullBlockRenderer.class) {
            if (be instanceof SkullBlockEntity skull) {
                return (!skull.isAnimating && skull.getOwnerProfile() == null) ? Status.STATIC : Status.DYNAMIC;
            }
            return Status.DYNAMIC;
        }
        if (rc == LecternRenderer.class) {
            if (be instanceof LecternBlockEntity) {
                return state.getValueOrElse(LecternBlock.HAS_BOOK, false) ? Status.STATIC : Status.SKIP;
            }
            return Status.DYNAMIC;
        }
        if (rc == CopperGolemStatueBlockRenderer.class) {
            return (be instanceof CopperGolemStatueBlockEntity) ? Status.STATIC : Status.DYNAMIC;
        }
        if (rc == StandingSignRenderer.class || rc == HangingSignRenderer.class) {
            if (be instanceof SignBlockEntity sign) {
                SignText front = sign.getText(SignTextSlot.FRONT);
                SignText back = sign.getText(SignTextSlot.BACK);
                boolean hasFront = front.hasMessage(textFiltered);
                boolean hasBack = back.hasMessage(textFiltered);
                if (!hasFront && !hasBack) {
                    return Status.SKIP;
                }
                if ((hasFront && !isSignTextStatic(front, textFiltered)) || (hasBack && !isSignTextStatic(back, textFiltered))) {
                    return Status.DYNAMIC;
                }
                return Status.STATIC;
            }
            return Status.DYNAMIC;
        }
        return Status.DYNAMIC;
    }

    private static boolean isChestStatic(BlockEntity be, BlockState state, ClientLevel level, long sectionKey, BuildFlags outFlags) {
        if (!(be instanceof LidBlockEntity)) {
            return false;
        }
        if (!isLidClosed(be)) {
            return false;
        }
        if (be instanceof ChestBlockEntity && state.getBlock() instanceof ChestBlock) {
            ChestType type = state.getValueOrElse(ChestBlock.TYPE, ChestType.SINGLE);
            if (type != ChestType.SINGLE) {
                BlockPos partnerPos = be.getBlockPos().relative(ChestBlock.getConnectedDirection(state));
                long partnerSection = SectionPos.asLong(partnerPos);
                if (partnerSection != sectionKey) {
                    outFlags.hasCrossBorderDoubleChest = true;
                    if (level.getChunkSource().getChunkNow(SectionPos.blockToSectionCoord(partnerPos.getX()),
                            SectionPos.blockToSectionCoord(partnerPos.getZ())) == null) {
                        return false; // partner chunk not loaded yet; keep dynamic until it loads
                    }
                }
                BlockEntity partner = level.getBlockEntity(partnerPos);
                if (partner instanceof ChestBlockEntity && !isLidClosed(partner)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean isLidClosed(BlockEntity be) {
        ChestLidController ctrl = null;
        if (be instanceof ChestBlockEntity chest) {
            ctrl = chest.chestLidController;
        } else if (be instanceof EnderChestBlockEntity ender) {
            ctrl = ender.chestLidController;
        }
        if (ctrl != null) {
            return !ctrl.shouldBeOpen && ctrl.openness == 0.0F && ctrl.oOpenness == 0.0F;
        }
        LidBlockEntity lid = (LidBlockEntity) be;
        return lid.getOpenNess(0.0F) == 0.0F && lid.getOpenNess(1.0F) == 0.0F;
    }

    private static boolean isSignTextStatic(SignText text, boolean filtered) {
        // Colored glowing signs toggle their outline at 16 blocks or when using a spyglass.
        // Non-glowing signs and glowing BLACK signs have distance-independent styling.
        if (text.hasGlowingText() && text.getColor() != DyeColor.BLACK) {
            return false;
        }
        for (Component line : text.getMessages(filtered)) {
            if (hasObfuscated(line)) {
                return false;
            }
        }
        return true;
    }

    private static boolean hasObfuscated(Component component) {
        if (component.getStyle().isObfuscated()) {
            return true;
        }
        for (Component sibling : component.getSiblings()) {
            if (hasObfuscated(sibling)) {
                return true;
            }
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    private <E extends BlockEntity, S extends BlockEntityRenderState> boolean captureBlockEntity(
            BlockEntityRenderer<?, ?> rawRenderer,
            BlockEntity rawBe,
            int lx,
            int ly,
            int lz,
            int viewDist,
            boolean textFiltered
    ) {
        BlockEntityRenderer<E, S> renderer = (BlockEntityRenderer<E, S>) rawRenderer;
        E be = (E) rawBe;

        // Mark rollback points in case this BE emits an unsupported RenderType or submit type.
        int prevBucketCount = buckets.size();
        for (int i = 0; i < prevBucketCount; i++) {
            buckets.get(i).mark();
        }
        int prevAnimCount = animatedSpritesScratch.size();

        S state = (S) reusableStates.computeIfAbsent(renderer.getClass(), k -> renderer.createRenderState());
        try {
            renderer.extractRenderState(be, state, 0.0F, Vec3.ZERO, null);
            if (be instanceof SignBlockEntity sign && state instanceof SignRenderState signState) {
                // Restore both faces directly so camera-dependent sign-cull mods (e.g. MoreCulling) cannot drop the
                // back face at bake time; hardware back-face culling handles hidden faces on the GPU.
                SignText front = sign.getText(SignTextSlot.FRONT);
                SignText back = sign.getText(SignTextSlot.BACK);
                signState.frontText = front.hasMessage(textFiltered) ? front : null;
                signState.backText = back.hasMessage(textFiltered) ? back : null;
                signState.isTextFilteringEnabled = textFiltered;
                signState.drawOutline = false;
            }

            poseStack.pushPose();
            poseStack.setIdentity();
            poseStack.translate(lx, ly, lz);

            collector.begin((lx & 0xFF) | ((ly & 0xFF) << 8) | ((lz & 0xFF) << 16) | ((viewDist & 0xFF) << 24));
            renderer.submit(state, poseStack, collector, dummyCamera);
            poseStack.popPose();

            if (!collector.rejected) {
                return true;
            }
        } catch (Throwable t) {
            Allotrope.LOG.warn("[static_be] fallback to dynamic for {} at {}: {}", be.getType(), be.getBlockPos(), t.toString());
            while (!poseStack.isEmpty()) {
                poseStack.popPose();
            }
            scratch.clear();
        }

        // Roll back any vertices emitted by this BE
        for (int i = 0; i < prevBucketCount; i++) {
            buckets.get(i).rollback();
        }
        while (buckets.size() > prevBucketCount) {
            BucketBuilder removed = buckets.remove(buckets.size() - 1);
            bucketByType.remove(removed.renderType);
            activeBucketCount--;
        }
        while (animatedSpritesScratch.size() > prevAnimCount) {
            TextureAtlasSprite s = animatedSpritesScratch.remove(animatedSpritesScratch.size() - 1);
            animatedSpritesSeen.remove(s);
        }
        return false;
    }

    private BucketBuilder getOrCreateBucket(RenderType renderType, StaticBePipelines.StaticPipelineInfo info) {
        BucketBuilder b = bucketByType.get(renderType);
        if (b != null) {
            return b;
        }
        if (activeBucketCount < bucketPool.size()) {
            b = bucketPool.get(activeBucketCount++);
        } else {
            b = new BucketBuilder();
            bucketPool.add(b);
            activeBucketCount++;
        }
        b.init(renderType, info);
        buckets.add(b);
        bucketByType.put(renderType, b);
        return b;
    }

    private void recordAnimatedSprite(@Nullable UvMapping uvMapping) {
        if (Modules.SODIUM && uvMapping instanceof TextureAtlasSprite sprite && sprite.contents().isAnimated()) {
            if (animatedSpritesSeen.putIfAbsent(sprite, Boolean.TRUE) == null) {
                animatedSpritesScratch.add(sprite);
            }
        }
    }

    private static int alignUp(int value, int alignment) {
        int rem = value % alignment;
        return rem == 0 ? value : value + (alignment - rem);
    }

    void close() {
        scratch.close();
        for (BucketBuilder b : bucketPool) {
            b.free();
        }
        bucketPool.clear();
        buckets.clear();
        bucketByType.clear();
    }

    private final class CapturingCollector implements SubmitNodeCollector {
        private int packedCenter;
        private boolean rejected;
        private final Matrix4f glyphPose = new Matrix4f();
        private int glyphLight;
        private Font.DisplayMode glyphDisplayMode = Font.DisplayMode.NORMAL;

        private final Font.GlyphVisitor glyphVisitor = new Font.GlyphVisitor() {
            @Override
            public void acceptRenderable(TextRenderable renderable) {
                if (rejected) {
                    return;
                }
                RenderType rt = renderable.renderType(glyphDisplayMode);
                StaticBePipelines.StaticPipelineInfo info = StaticBePipelines.forRenderType(rt);
                if (info == null || !info.isText()) {
                    rejected = true;
                    return;
                }
                BufferBuilder bb = new BufferBuilder(scratch, PrimitiveTopology.QUADS, info.baseFormat());
                renderable.render(glyphPose, bb, glyphLight, false);
                MeshData mesh = bb.build();
                if (mesh != null) {
                    try {
                        int vtx = mesh.drawState().vertexCount();
                        if (vtx > 0) {
                            getOrCreateBucket(rt, info).appendPacked(mesh.vertexBuffer(), vtx, info.baseVertexSize(), packedCenter);
                        }
                    } finally {
                        mesh.close();
                    }
                }
                scratch.clear();
            }
        };

        void begin(int packedCenter) {
            this.packedCenter = packedCenter;
            this.rejected = false;
        }

        @Override
        public OrderedSubmitNodeCollector order(int order) {
            if (order != 0) {
                rejected = true;
            }
            return this;
        }

        @Override
        public <S> void submitModel(
                Model<? super S> model,
                S state,
                PoseStack poseStack,
                RenderType renderType,
                int lightCoords,
                int overlayCoords,
                int tintedColor,
                @Nullable UvMapping uvMapping,
                int outlineColor
        ) {
            if (rejected) {
                return;
            }
            if (outlineColor != 0) {
                rejected = true;
                return;
            }
            StaticBePipelines.StaticPipelineInfo info = StaticBePipelines.forRenderType(renderType);
            if (info == null || info.isText()) {
                rejected = true;
                return;
            }
            recordAnimatedSprite(uvMapping);
            BufferBuilder bb = new BufferBuilder(scratch, PrimitiveTopology.QUADS, info.baseFormat());
            VertexConsumer consumer = uvMapping != null ? uvMapping.wrap(bb) : bb;
            model.setupAnim(state);
            model.renderToBuffer(poseStack, consumer, lightCoords, overlayCoords, tintedColor);
            MeshData mesh = bb.build();
            if (mesh != null) {
                try {
                    int vtx = mesh.drawState().vertexCount();
                    if (vtx > 0) {
                        getOrCreateBucket(renderType, info).appendPacked(mesh.vertexBuffer(), vtx, info.baseVertexSize(), packedCenter);
                    }
                } finally {
                    mesh.close();
                }
            }
            scratch.clear();
        }

        @Override
        public void submitText(
                PoseStack poseStack,
                float x,
                float y,
                FormattedCharSequence string,
                boolean dropShadow,
                Font.DisplayMode displayMode,
                int lightCoords,
                int color,
                int backgroundColor,
                int outlineColor
        ) {
            if (rejected) {
                return;
            }
            if (displayMode == Font.DisplayMode.SEE_THROUGH || ARGB.alpha(color) != 255 || ARGB.alpha(backgroundColor) != 0) {
                rejected = true;
                return;
            }
            Font font = Minecraft.getInstance().font;
            glyphPose.set(poseStack.last().pose());
            glyphLight = lightCoords;
            if (outlineColor == 0) {
                glyphDisplayMode = displayMode;
                Font.PreparedText prepared = font.prepareText(string, x, y, color, dropShadow, false, backgroundColor);
                prepared.visit(glyphVisitor);
            } else {
                Font.PreparedText outline = font.prepare8xTextOutline(string, x, y, outlineColor);
                Font.PreparedText text = font.prepareText(string, x, y, color, false, false, 0);
                glyphDisplayMode = Font.DisplayMode.NORMAL;
                outline.visit(glyphVisitor);
                glyphDisplayMode = Font.DisplayMode.POLYGON_OFFSET;
                text.visit(glyphVisitor);
            }
        }

        @Override
        public void submitShadow(PoseStack poseStack, float radius, List<EntityRenderState.ShadowPiece> pieces) {
            rejected = true;
        }

        @Override
        public void submitNameTag(PoseStack poseStack, @Nullable Vec3 nameTagAttachment, int offset, Component name, boolean seeThrough, int lightCoords, CameraRenderState camera) {
            rejected = true;
        }

        @Override
        public void submitTextBackground(PoseStack poseStack, float x0, float y0, float x1, float y1, int color, Font.DisplayMode displayMode, int lightCoords) {
            rejected = true;
        }

        @Override
        public void submitFlame(PoseStack poseStack, EntityRenderState renderState, Quaternionf rotation) {
            rejected = true;
        }

        @Override
        public void submitLeash(PoseStack poseStack, EntityRenderState.LeashState leashState) {
            rejected = true;
        }

        @Override
        public <S> void submitCrumblingOverlay(Model<? super S> model, S state, PoseStack poseStack, RenderType renderType, int lightCoords, int overlayCoords, int tintedColor, ModelFeatureRenderer.CrumblingOverlay crumblingOverlay) {
            rejected = true;
        }

        @Override
        public void submitMovingBlock(PoseStack poseStack, MovingBlockRenderState movingBlockRenderState, int outlineColor) {
            rejected = true;
        }

        @Override
        public void submitBlockModel(PoseStack poseStack, RenderType renderType, List<BlockStateModelPart> parts, int[] tintLayers, int lightCoords, int overlayCoords, int outlineColor) {
            rejected = true;
        }

        @Override
        public void submitBreakingBlockModel(PoseStack poseStack, List<BlockStateModelPart> parts, int progress, boolean isBlockTranslucent) {
            rejected = true;
        }

        @Override
        public void submitShapeOutline(PoseStack poseStack, VoxelShape shape, RenderType renderType, int color, float width, boolean afterTerrain) {
            rejected = true;
        }

        @Override
        public void submitItem(PoseStack poseStack, ItemDisplayContext displayContext, int lightCoords, int overlayCoords, int outlineColor, int[] tintLayers, ItemQuads quads, ItemStackRenderState.FoilType foilType) {
            rejected = true;
        }

        @Override
        public void submitCustomGeometry(PoseStack poseStack, RenderType renderType, CustomGeometryRenderer customGeometryRenderer) {
            rejected = true;
        }

        @Override
        public void submitQuadParticleGroup(QuadParticleRenderState particles) {
            rejected = true;
        }

        @Override
        public void submitGizmoPrimitives(DrawableGizmoPrimitives.Group group, CameraRenderState camera, boolean onTop) {
            rejected = true;
        }
    }
}
