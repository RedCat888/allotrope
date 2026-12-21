package dev.allotrope.mixin.render_fast;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.allotrope.mixin.model_cache.BufferBuilderAccess;
import java.util.Map;
import java.util.function.Function;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.state.level.QuadParticleRenderState;
import org.lwjgl.system.MemoryUtil;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Eliminates per-particle {@code HashMap.computeIfAbsent} in {@link QuadParticleRenderState#add} (via 1-entry MRU
 * layer cache) and replaces per-particle {@code MemoryStack}/quaternion vertex loops in
 * {@link QuadParticleRenderState#buildLayer} with a single-reserve bulk {@link MemoryUtil} writer that reuses the
 * rotated camera basis vectors {@code (right, up)} across all particles sharing the same orientation quaternion.
 */
@Mixin(QuadParticleRenderState.class)
public abstract class QuadParticleRenderStateFastMixin {
    @Unique private static final int PARTICLE_VERTEX_STRIDE = 28;
    @Unique private static final int PARTICLE_QUAD_BYTES = PARTICLE_VERTEX_STRIDE * 4;

    @Shadow @Final private Map<SingleQuadParticle.Layer, Object> particles;

    @Unique private SingleQuadParticle.Layer allotrope$lastLayer0;
    @Unique private Object allotrope$lastStorage0;
    @Unique private SingleQuadParticle.Layer allotrope$lastLayer1;
    @Unique private Object allotrope$lastStorage1;

    @Redirect(
            method = "add",
            at = @At(
                    value = "INVOKE",
                    target = "Ljava/util/Map;computeIfAbsent(Ljava/lang/Object;Ljava/util/function/Function;)Ljava/lang/Object;"
            )
    )
    @SuppressWarnings("unchecked")
    private Object allotrope$cachedStorage(Map<Object, Object> map, Object layerObj, Function<Object, Object> factory) {
        if (layerObj == this.allotrope$lastLayer0 && this.allotrope$lastStorage0 != null) {
            return this.allotrope$lastStorage0;
        }
        if (layerObj == this.allotrope$lastLayer1 && this.allotrope$lastStorage1 != null) {
            return this.allotrope$lastStorage1;
        }
        Object storage = map.computeIfAbsent(layerObj, factory);
        this.allotrope$lastLayer1 = this.allotrope$lastLayer0;
        this.allotrope$lastStorage1 = this.allotrope$lastStorage0;
        this.allotrope$lastLayer0 = (SingleQuadParticle.Layer) layerObj;
        this.allotrope$lastStorage0 = storage;
        return storage;
    }

    @Inject(method = "buildLayer", at = @At("HEAD"), cancellable = true)
    private void allotrope$fastBuildLayer(SingleQuadParticle.Layer layer, VertexConsumer consumer, CallbackInfo ci) {
        if (!(consumer instanceof BufferBuilder bb)) {
            return;
        }
        BufferBuilderAccess ba = (BufferBuilderAccess) bb;
        if (!ba.allotrope$building()
                || ba.allotrope$elementsToFill() != 0
                || ba.allotrope$format() != DefaultVertexFormat.PARTICLE
                || ba.allotrope$vertexSize() != PARTICLE_VERTEX_STRIDE) {
            return;
        }
        Object storageObj = (layer == this.allotrope$lastLayer0 && this.allotrope$lastStorage0 != null)
                ? this.allotrope$lastStorage0
                : (layer == this.allotrope$lastLayer1 && this.allotrope$lastStorage1 != null)
                ? this.allotrope$lastStorage1
                : this.particles.get(layer);
        if (storageObj == null) {
            ci.cancel();
            return;
        }
        if (!(storageObj instanceof QuadParticleStorageAccessor storage)) {
            return;
        }
        int count = storage.allotrope$count();
        if (count <= 0) {
            ci.cancel();
            return;
        }
        float[] f = storage.allotrope$floatValues();
        int[] iv = storage.allotrope$intValues();

        long dst = ba.allotrope$buffer().reserve(count * PARTICLE_QUAD_BYTES);
        long p = dst;

        // Cached quaternion basis vectors (almost all billboard particles share camera.rotation())
        float lastQx = Float.NaN, lastQy = Float.NaN, lastQz = Float.NaN, lastQw = Float.NaN;
        float rx = 1.0F, ry = 0.0F, rz = 0.0F;
        float ux = 0.0F, uy = 1.0F, uz = 0.0F;

        for (int i = 0, fi = 0, ii = 0; i < count; i++, fi += 12, ii += 2) {
            float x = f[fi];
            float y = f[fi + 1];
            float z = f[fi + 2];
            float qx = f[fi + 3];
            float qy = f[fi + 4];
            float qz = f[fi + 5];
            float qw = f[fi + 6];
            float s = f[fi + 7];
            float u0 = f[fi + 8];
            float u1 = f[fi + 9];
            float v0 = f[fi + 10];
            float v1 = f[fi + 11];
            int argb = iv[ii];
            int abgr = (argb & 0xFF00FF00) | ((argb & 0xFF) << 16) | ((argb >>> 16) & 0xFF);
            int light = iv[ii + 1];

            if (qx != lastQx || qy != lastQy || qz != lastQz || qw != lastQw) {
                lastQx = qx;
                lastQy = qy;
                lastQz = qz;
                lastQw = qw;
                float xx = qx * qx, yy = qy * qy, zz = qz * qz, ww = qw * qw;
                float xy = qx * qy, xz = qx * qz, yz = qy * qz;
                float xw = qx * qw, yw = qy * qw, zw = qz * qw;
                rx = ww + xx - yy - zz;
                ry = 2.0F * (xy + zw);
                rz = 2.0F * (xz - yw);
                ux = 2.0F * (xy - zw);
                uy = ww - xx + yy - zz;
                uz = 2.0F * (yz + xw);
            }

            float dx0 = rx - ux, dy0 = ry - uy, dz0 = rz - uz;
            float dx1 = rx + ux, dy1 = ry + uy, dz1 = rz + uz;

            // Vertex 0: (+1, -1), (u1, v1)
            MemoryUtil.memPutFloat(p,      dx0 * s + x);
            MemoryUtil.memPutFloat(p + 4,  dy0 * s + y);
            MemoryUtil.memPutFloat(p + 8,  dz0 * s + z);
            MemoryUtil.memPutFloat(p + 12, u1);
            MemoryUtil.memPutFloat(p + 16, v1);
            MemoryUtil.memPutInt(p + 20,   abgr);
            MemoryUtil.memPutInt(p + 24,   light);

            // Vertex 1: (+1, +1), (u1, v0)
            MemoryUtil.memPutFloat(p + 28, dx1 * s + x);
            MemoryUtil.memPutFloat(p + 32, dy1 * s + y);
            MemoryUtil.memPutFloat(p + 36, dz1 * s + z);
            MemoryUtil.memPutFloat(p + 40, u1);
            MemoryUtil.memPutFloat(p + 44, v0);
            MemoryUtil.memPutInt(p + 48,   abgr);
            MemoryUtil.memPutInt(p + 52,   light);

            // Vertex 2: (-1, +1), (u0, v0)
            MemoryUtil.memPutFloat(p + 56, -dx0 * s + x);
            MemoryUtil.memPutFloat(p + 60, -dy0 * s + y);
            MemoryUtil.memPutFloat(p + 64, -dz0 * s + z);
            MemoryUtil.memPutFloat(p + 68, u0);
            MemoryUtil.memPutFloat(p + 72, v0);
            MemoryUtil.memPutInt(p + 76,   abgr);
            MemoryUtil.memPutInt(p + 80,   light);

            // Vertex 3: (-1, -1), (u0, v1)
            MemoryUtil.memPutFloat(p + 84,  -dx1 * s + x);
            MemoryUtil.memPutFloat(p + 88,  -dy1 * s + y);
            MemoryUtil.memPutFloat(p + 92,  -dz1 * s + z);
            MemoryUtil.memPutFloat(p + 96,  u0);
            MemoryUtil.memPutFloat(p + 100, v1);
            MemoryUtil.memPutInt(p + 104,   abgr);
            MemoryUtil.memPutInt(p + 108,   light);

            p += PARTICLE_QUAD_BYTES;
        }

        ba.allotrope$setVertices(ba.allotrope$vertices() + (count << 2));
        ba.allotrope$setVertexPointer(p - PARTICLE_VERTEX_STRIDE);
        ba.allotrope$setElementsToFill(0);
        ci.cancel();
    }
}
