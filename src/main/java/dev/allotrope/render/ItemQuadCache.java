package dev.allotrope.render;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.allotrope.Modules;
import dev.allotrope.mixin.model_cache.BufferBuilderAccess;
import dev.allotrope.mixin.model_cache.ByteBufferBuilderAccess;
import dev.allotrope.mixin.model_cache.PoseAccess;
import dev.allotrope.render.staticbe.SodiumSpriteHelper;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.renderer.feature.ItemFeatureRenderer;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.Direction;
import net.minecraft.util.ARGB;
import net.minecraft.util.LightCoordsUtil;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3fc;
import org.lwjgl.system.MemoryUtil;

/**
 * Accelerates {@link ItemFeatureRenderer#prepareMainSubmit} for single-RenderType item submits using two tiers:
 * <ol>
 *   <li>Exact / translation-only off-heap vertex-byte replay for stationary items (item frames, 3D HUD).</li>
 *   <li>Pose-independent flat-array {@link ItemTemplate} emitter for rotating/bobbing items (first-person hands,
 *       spinning dropped items): precomputes the 6 axis-aligned packed normals once per submit, reserves the entire
 *       destination range once, transforms vertices in a tight scalar loop directly into {@link BufferBuilder}, and
 *       marks unique animated sprites active once per submit.</li>
 * </ol>
 */
public final class ItemQuadCache {
    public static boolean enabled = true;
    private static final boolean CACHE_ON = !Boolean.getBoolean("allotrope.item_cache.off");
    private static final boolean TEMPLATE_ON = !Boolean.getBoolean("allotrope.item_template.off");
    private static final int MAX_ENTRIES = 8192;
    private static final int MAX_TEMPLATES = 2048;
    private static final long MAX_BYTES = 16L * 1024 * 1024;
    private static final int EVICT_FRAMES = 120;
    private static final int SEEN_MASK = (1 << 14) - 1;

    private static final int ENTITY_STRIDE = DefaultVertexFormat.ENTITY.getVertexSize();
    private static final int BLOCK_STRIDE = DefaultVertexFormat.BLOCK.getVertexSize();
    private static final boolean ENTITY_LAYOUT_OK = ENTITY_STRIDE == 36;
    private static final boolean BLOCK_LAYOUT_OK = BLOCK_STRIDE == 28;
    private static final TextureAtlasSprite[] EMPTY_SPRITES = new TextureAtlasSprite[0];

    private static final IdentityHashMap<List<BakedQuad>, ItemTemplate> TEMPLATES = new IdentityHashMap<>(256);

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
    private static final int[] SCRATCH_NORMALS = new int[6];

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

    /** Pose-independent packed CPU geometry for an immutable {@code List<BakedQuad>}. */
    private static final class ItemTemplate {
        final RenderType uniformNoneType;
        final RenderType uniformStandardType;
        final boolean templateEligible;
        final int quadCount;
        final float[] pos;        // quadCount * 12 (4 verts * xyz)
        final float[] uv;         // quadCount * 8  (4 verts * uv)
        final byte[] dirOrd;      // quadCount (Direction.ordinal() 0..5)
        final int[] tintIndex;    // quadCount (-1 if untinted)
        final byte[] emission;    // quadCount (0..15)
        final boolean anyTinted;
        final boolean anyEmission;
        final TextureAtlasSprite[] uniqueSprites;
        int exactLookups;
        int exactHits;
        int bypassExact;

        ItemTemplate(List<BakedQuad> quads) {
            int n = quads.size();
            this.quadCount = n;
            if (n == 0) {
                this.uniformNoneType = null;
                this.uniformStandardType = null;
                this.templateEligible = false;
                this.pos = null;
                this.uv = null;
                this.dirOrd = null;
                this.tintIndex = null;
                this.emission = null;
                this.anyTinted = false;
                this.anyEmission = false;
                this.uniqueSprites = EMPTY_SPRITES;
                return;
            }
            BakedQuad firstQ = quads.get(0);
            BakedQuad.MaterialInfo firstMat = firstQ.materialInfo();
            RenderType uNone = firstMat.itemRenderType();
            RenderType uStd = firstMat.itemGlintRenderType();
            boolean eligible = true;
            for (int i = 1; i < n; i++) {
                BakedQuad.MaterialInfo mat = quads.get(i).materialInfo();
                if (uNone != null && mat.itemRenderType() != uNone) uNone = null;
                if (uStd != null && mat.itemGlintRenderType() != uStd) uStd = null;
            }
            this.uniformNoneType = uNone;
            this.uniformStandardType = uStd;

            if (uNone == null) {
                this.templateEligible = false;
                this.pos = null;
                this.uv = null;
                this.dirOrd = null;
                this.tintIndex = null;
                this.emission = null;
                this.anyTinted = false;
                this.anyEmission = false;
                this.uniqueSprites = EMPTY_SPRITES;
                return;
            }

            float[] p = new float[n * 12];
            float[] u = new float[n * 8];
            byte[] d = new byte[n];
            int[] ti = new int[n];
            byte[] em = new byte[n];
            boolean hasTint = false;
            boolean hasEm = false;
            List<TextureAtlasSprite> sprites = new ArrayList<>(2);

            for (int i = 0; i < n; i++) {
                BakedQuad q = quads.get(i);
                BakedQuad.MaterialInfo mat = q.materialInfo();
                if (mat.shadeDirectionOverride() != null) {
                    eligible = false;
                    break;
                }
                int po = i * 12;
                int uo = i * 8;
                Vector3fc v0 = q.position0();
                p[po] = v0.x(); p[po + 1] = v0.y(); p[po + 2] = v0.z();
                Vector3fc v1 = q.position1();
                p[po + 3] = v1.x(); p[po + 4] = v1.y(); p[po + 5] = v1.z();
                Vector3fc v2 = q.position2();
                p[po + 6] = v2.x(); p[po + 7] = v2.y(); p[po + 8] = v2.z();
                Vector3fc v3 = q.position3();
                p[po + 9] = v3.x(); p[po + 10] = v3.y(); p[po + 11] = v3.z();

                long uv0 = q.packedUV0();
                u[uo] = UVPair.unpackU(uv0); u[uo + 1] = UVPair.unpackV(uv0);
                long uv1 = q.packedUV1();
                u[uo + 2] = UVPair.unpackU(uv1); u[uo + 3] = UVPair.unpackV(uv1);
                long uv2 = q.packedUV2();
                u[uo + 4] = UVPair.unpackU(uv2); u[uo + 5] = UVPair.unpackV(uv2);
                long uv3 = q.packedUV3();
                u[uo + 6] = UVPair.unpackU(uv3); u[uo + 7] = UVPair.unpackV(uv3);

                d[i] = (byte) q.direction().ordinal();
                int tintIdx = mat.isTinted() ? mat.tintIndex() : -1;
                ti[i] = tintIdx;
                if (tintIdx >= 0) hasTint = true;
                int lightEm = mat.lightEmission();
                em[i] = (byte) lightEm;
                if (lightEm != 0) hasEm = true;

                TextureAtlasSprite sp = mat.sprite();
                if (sp != null && !containsIdentity(sprites, sp)) {
                    sprites.add(sp);
                }
            }

            this.templateEligible = eligible;
            this.pos = eligible ? p : null;
            this.uv = eligible ? u : null;
            this.dirOrd = eligible ? d : null;
            this.tintIndex = eligible ? ti : null;
            this.emission = eligible ? em : null;
            this.anyTinted = hasTint;
            this.anyEmission = hasEm;
            this.uniqueSprites = sprites.isEmpty() ? EMPTY_SPRITES : sprites.toArray(EMPTY_SPRITES);
        }

        private static boolean containsIdentity(List<TextureAtlasSprite> list, TextureAtlasSprite sp) {
            for (int i = 0, s = list.size(); i < s; i++) {
                if (list.get(i) == sp) return true;
            }
            return false;
        }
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

    private static ItemTemplate getTemplate(List<BakedQuad> quads) {
        ItemTemplate tpl = TEMPLATES.get(quads);
        if (tpl == null) {
            if (TEMPLATES.size() >= MAX_TEMPLATES) {
                TEMPLATES.clear();
            }
            tpl = new ItemTemplate(quads);
            TEMPLATES.put(quads, tpl);
        }
        return tpl;
    }

    /** Returns the uniform RenderType if all quads share one (non-SPECIAL foil), or null if mixed/empty. */
    public static RenderType uniformRenderType(ItemFeatureRenderer.Submit submit) {
        if (!enabled || !CACHE_ON) return null;
        ItemStackRenderState.FoilType foil = submit.foilType();
        if (foil == ItemStackRenderState.FoilType.SPECIAL) return null;
        List<BakedQuad> quads = submit.quads();
        if (quads.isEmpty()) return null;
        ItemTemplate tpl = getTemplate(quads);
        return foil == ItemStackRenderState.FoilType.STANDARD ? tpl.uniformStandardType : tpl.uniformNoneType;
    }

    /**
     * Tries exact-pose byte replay first, then pose-independent {@link ItemTemplate} direct emission for eligible
     * {@code FoilType.NONE} items. Returns {@code true} if the submit was completely emitted.
     */
    public static boolean tryReplay(ItemFeatureRenderer.Submit submit, RenderType type, VertexConsumer vc) {
        if (!(vc instanceof BufferBuilder bb)) return false;
        BufferBuilderAccess ba = (BufferBuilderAccess) bb;
        int stride = ba.allotrope$vertexSize();
        if (stride < 12 || (stride & 3) != 0 || ba.allotrope$elementsToFill() != 0 || !ba.allotrope$building()) {
            return false;
        }
        var fmt = ba.allotrope$format();
        boolean isEntity = fmt == DefaultVertexFormat.ENTITY;
        boolean isBlock = !isEntity && fmt == DefaultVertexFormat.BLOCK;
        if (!isEntity && !isBlock) {
            return false;
        }
        List<BakedQuad> quads = submit.quads();
        ItemTemplate tpl = getTemplate(quads);
        boolean canTemplate = TEMPLATE_ON && tpl.templateEligible && submit.foilType() == ItemStackRenderState.FoilType.NONE
                && ((isEntity && ENTITY_LAYOUT_OK) || (isBlock && BLOCK_LAYOUT_OK));

        // Fast bypass for continuously rotating/bobbing items: skip exact-pose hashing & go straight to ItemTemplate
        if (canTemplate && tpl.bypassExact > 0) {
            tpl.bypassExact--;
            emitTemplate(tpl, submit, ba, isEntity, 0L, type, false);
            return true;
        }

        // Tier 1: exact / translation-only off-heap byte replay
        long hash = buildKey(submit);
        hash = hash * 31 + System.identityHashCode(quads);
        hash = hash * 31 + System.identityHashCode(type);
        lastHash = hash;
        Entry hit = find(quads, type, hash, key, keyLen);
        tpl.exactLookups++;
        if (hit != null && hit.stride == stride) {
            tpl.exactHits++;
            if (tpl.exactLookups >= 64) {
                if (tpl.exactHits * 4 < tpl.exactLookups) tpl.bypassExact = 256;
                tpl.exactLookups = 0;
                tpl.exactHits = 0;
            }
            hit.lastUsed = frame;
            replay(ba, hit, tx, ty, tz);
            if (Modules.SODIUM && tpl.uniqueSprites.length > 0) {
                SodiumSpriteHelper.markActive(tpl.uniqueSprites);
            }
            return true;
        }
        if (tpl.exactLookups >= 64) {
            if (tpl.exactHits * 4 < tpl.exactLookups) tpl.bypassExact = 256;
            tpl.exactLookups = 0;
            tpl.exactHits = 0;
        }

        // Tier 2: pose-independent direct template emission (handles bobbing hands & spinning dropped items at 100% hit rate)
        if (canTemplate) {
            emitTemplate(tpl, submit, ba, isEntity, hash, type, true);
            return true;
        }
        return false;
    }

    private static void emitTemplate(
            ItemTemplate tpl,
            ItemFeatureRenderer.Submit submit,
            BufferBuilderAccess ba,
            boolean isEntity,
            long hash,
            RenderType type,
            boolean allowPromote
    ) {
        int qCount = tpl.quadCount;
        int verts = qCount << 2;
        int stride = isEntity ? ENTITY_STRIDE : BLOCK_STRIDE;
        int totalBytes = verts * stride;
        long baseDst = ba.allotrope$buffer().reserve(totalBytes);

        PoseStack.Pose pose = submit.pose();
        Matrix4f m = pose.pose();
        float m00 = m.m00(), m01 = m.m01(), m02 = m.m02();
        float m10 = m.m10(), m11 = m.m11(), m12 = m.m12();
        float m20 = m.m20(), m21 = m.m21(), m22 = m.m22();
        float m30 = m.m30(), m31 = m.m31(), m32 = m.m32();

        int[] tints = submit.tintLayers();
        int tintLen = tints == null ? 0 : tints.length;
        int baseLight = submit.lightCoords();
        int overlay = submit.overlayCoords();
        boolean anyTinted = tpl.anyTinted;
        boolean anyEmission = tpl.anyEmission;

        float[] pos = tpl.pos;
        float[] uv = tpl.uv;
        int[] tintIdx = tpl.tintIndex;
        byte[] em = tpl.emission;

        long d = baseDst;
        if (isEntity) {
            // Precompute all 6 axis-aligned packed normals ONCE for the entire item
            computeAxisNormals(pose, SCRATCH_NORMALS);
            int[] normals = SCRATCH_NORMALS;
            byte[] dirOrd = tpl.dirOrd;
            for (int q = 0, po = 0, uo = 0; q < qCount; q++, po += 12, uo += 8) {
                int abgr = -1;
                if (anyTinted) {
                    int ti = tintIdx[q];
                    if (ti >= 0 && ti < tintLen) {
                        abgr = ARGB.toABGR(tints[ti]);
                    }
                }
                int light = anyEmission && em[q] != 0
                        ? LightCoordsUtil.lightCoordsWithEmission(baseLight, em[q] & 0xFF)
                        : baseLight;
                int norm = normals[dirOrd[q]];

                for (int v = 0; v < 4; v++, d += 36) {
                    float px = pos[po + v * 3];
                    float py = pos[po + v * 3 + 1];
                    float pz = pos[po + v * 3 + 2];
                    float wx = Math.fma(m00, px, Math.fma(m10, py, Math.fma(m20, pz, m30)));
                    float wy = Math.fma(m01, px, Math.fma(m11, py, Math.fma(m21, pz, m31)));
                    float wz = Math.fma(m02, px, Math.fma(m12, py, Math.fma(m22, pz, m32)));
                    MemoryUtil.memPutFloat(d, wx);
                    MemoryUtil.memPutFloat(d + 4, wy);
                    MemoryUtil.memPutFloat(d + 8, wz);
                    MemoryUtil.memPutInt(d + 12, abgr);
                    MemoryUtil.memPutFloat(d + 16, uv[uo + (v << 1)]);
                    MemoryUtil.memPutFloat(d + 20, uv[uo + (v << 1) + 1]);
                    MemoryUtil.memPutInt(d + 24, overlay);
                    MemoryUtil.memPutInt(d + 28, light);
                    MemoryUtil.memPutInt(d + 32, norm);
                }
            }
        } else {
            for (int q = 0, po = 0, uo = 0; q < qCount; q++, po += 12, uo += 8) {
                int abgr = -1;
                if (anyTinted) {
                    int ti = tintIdx[q];
                    if (ti >= 0 && ti < tintLen) {
                        abgr = ARGB.toABGR(tints[ti]);
                    }
                }
                int light = anyEmission && em[q] != 0
                        ? LightCoordsUtil.lightCoordsWithEmission(baseLight, em[q] & 0xFF)
                        : baseLight;

                for (int v = 0; v < 4; v++, d += 28) {
                    float px = pos[po + v * 3];
                    float py = pos[po + v * 3 + 1];
                    float pz = pos[po + v * 3 + 2];
                    float wx = Math.fma(m00, px, Math.fma(m10, py, Math.fma(m20, pz, m30)));
                    float wy = Math.fma(m01, px, Math.fma(m11, py, Math.fma(m21, pz, m31)));
                    float wz = Math.fma(m02, px, Math.fma(m12, py, Math.fma(m22, pz, m32)));
                    MemoryUtil.memPutFloat(d, wx);
                    MemoryUtil.memPutFloat(d + 4, wy);
                    MemoryUtil.memPutFloat(d + 8, wz);
                    MemoryUtil.memPutInt(d + 12, abgr);
                    MemoryUtil.memPutFloat(d + 16, uv[uo + (v << 1)]);
                    MemoryUtil.memPutFloat(d + 20, uv[uo + (v << 1) + 1]);
                    MemoryUtil.memPutInt(d + 24, light);
                }
            }
        }

        ba.allotrope$setVertices(ba.allotrope$vertices() + verts);
        ba.allotrope$setVertexPointer(baseDst + totalBytes - stride);
        ba.allotrope$setElementsToFill(0);

        if (Modules.SODIUM && tpl.uniqueSprites.length > 0) {
            SodiumSpriteHelper.markActive(tpl.uniqueSprites);
        }

        // Promote repeated identical poses into Tier 1 exact byte cache
        if (allowPromote) {
            int slot = (int) (hash ^ (hash >>> 32)) & SEEN_MASK;
            long tag = (hash == 0 ? 1L : hash);
            boolean seenBefore = seenPrev[slot] == tag || seenCur[slot] == tag;
            seenPrev[slot] = seenCur[slot];
            seenCur[slot] = tag;
            if (seenBefore && bytesCached + totalBytes <= MAX_BYTES && size < MAX_ENTRIES) {
                store(submit.quads(), type, hash, Arrays.copyOf(key, keyLen), baseDst, verts, totalBytes, stride, tx, ty, tz);
            }
        }
    }

    private static void computeAxisNormals(PoseStack.Pose pose, int[] out) {
        Matrix3f nm = pose.normal();
        boolean trusted = ((PoseAccess) (Object) pose).allotrope$trustedNormals();
        // Direction enum order: DOWN(0,-1,0), UP(0,1,0), NORTH(0,0,-1), SOUTH(0,0,1), WEST(-1,0,0), EAST(1,0,0)
        float ux = nm.m10(), uy = nm.m11(), uz = nm.m12();
        float sx = nm.m20(), sy = nm.m21(), sz = nm.m22();
        float ex = nm.m00(), ey = nm.m01(), ez = nm.m02();
        if (!trusted) {
            float invU = org.joml.Math.invsqrt(Math.fma(ux, ux, Math.fma(uy, uy, uz * uz)));
            ux *= invU; uy *= invU; uz *= invU;
            float invS = org.joml.Math.invsqrt(Math.fma(sx, sx, Math.fma(sy, sy, sz * sz)));
            sx *= invS; sy *= invS; sz *= invS;
            float invE = org.joml.Math.invsqrt(Math.fma(ex, ex, Math.fma(ey, ey, ez * ez)));
            ex *= invE; ey *= invE; ez *= invE;
        }
        out[Direction.DOWN.ordinal()] = packNormal(-ux, -uy, -uz);
        out[Direction.UP.ordinal()] = packNormal(ux, uy, uz);
        out[Direction.NORTH.ordinal()] = packNormal(-sx, -sy, -sz);
        out[Direction.SOUTH.ordinal()] = packNormal(sx, sy, sz);
        out[Direction.WEST.ordinal()] = packNormal(-ex, -ey, -ez);
        out[Direction.EAST.ordinal()] = packNormal(ex, ey, ez);
    }

    private static int packNormal(float x, float y, float z) {
        int bx = ((int) (Math.clamp(x, -1.0F, 1.0F) * 127.0F)) & 0xFF;
        int by = ((int) (Math.clamp(y, -1.0F, 1.0F) * 127.0F)) & 0xFF;
        int bz = ((int) (Math.clamp(z, -1.0F, 1.0F) * 127.0F)) & 0xFF;
        return bx | (by << 8) | (bz << 16);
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
