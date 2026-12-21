package dev.allotrope.mixin.cube_instances;

import dev.allotrope.render.instances.DirectSpanDrawAccess;
import java.util.Arrays;
import net.minecraft.client.renderer.StagedVertexBuffer;
import org.lwjgl.system.MemoryUtil;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Attaches zero-copy native instance spans directly to {@link StagedVertexBuffer.Draw}. */
@Mixin(StagedVertexBuffer.Draw.class)
public abstract class StagedVertexBufferDrawMixin implements DirectSpanDrawAccess {
    @Shadow private int vertexBufferSize;
    @Shadow private int vertexCount;
    @Shadow private int indexCount;

    @Unique private long[] allotrope$spanPtrs;
    @Unique private int[] allotrope$spanBytes;
    @Unique private int allotrope$spanCount;

    @Override
    public void allotrope$appendDirectSpans(long[] ptrs, int[] boxes, int start, int count, int totalBoxes, int stride) {
        int cur = this.allotrope$spanCount;
        int needed = cur + count;
        long[] dp = this.allotrope$spanPtrs;
        int[] db = this.allotrope$spanBytes;
        if (dp == null || dp.length < needed) {
            int cap = Math.max(needed, dp == null ? 8 : dp.length << 1);
            dp = dp == null ? new long[cap] : Arrays.copyOf(dp, cap);
            db = db == null ? new int[cap] : Arrays.copyOf(db, cap);
            this.allotrope$spanPtrs = dp;
            this.allotrope$spanBytes = db;
        }
        int totalBytes = totalBoxes * stride;
        for (int i = 0; i < count; i++) {
            dp[cur + i] = ptrs[start + i];
            db[cur + i] = boxes[start + i] * stride;
        }
        this.allotrope$spanCount = needed;
        this.vertexBufferSize += totalBytes;
        this.vertexCount += totalBoxes;
        this.indexCount += totalBoxes;
    }

    @Override
    public boolean allotrope$hasDirectSpans() {
        return this.allotrope$spanCount > 0;
    }

    @Override
    public void allotrope$copyDirectSpansTo(long dstAddr) {
        int n = this.allotrope$spanCount;
        long[] dp = this.allotrope$spanPtrs;
        int[] db = this.allotrope$spanBytes;
        long dst = dstAddr;
        for (int i = 0; i < n; i++) {
            int bytes = db[i];
            MemoryUtil.memCopy(dp[i], dst, bytes);
            dst += bytes;
        }
    }

    @Inject(method = "freeVertexData", at = @At("TAIL"))
    private void allotrope$clearDirectSpans(CallbackInfo ci) {
        this.allotrope$spanCount = 0;
    }
}
