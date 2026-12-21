package dev.allotrope.mixin.cube_instances;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import dev.allotrope.render.instances.DirectSpanDrawAccess;
import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import net.minecraft.client.renderer.StagedVertexBuffer;
import org.lwjgl.system.MemoryUtil;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Streams {@link DirectSpanDrawAccess} cuboid instance spans straight into the mapped GPU staging buffer via
 * {@link MemoryUtil#memCopy}, eliminating intermediate {@code ByteBufferBuilder} copies, and accelerates regular
 * {@link ByteBufferBuilder.Result} slice copies with direct {@code memCopy}.
 */
@Mixin(StagedVertexBuffer.class)
public abstract class StagedVertexBufferUploadMixin {
    @WrapOperation(
            method = "uploadDrawsToBuffers",
            at = @At(
                    value = "INVOKE",
                    target = "Ljava/util/List;iterator()Ljava/util/Iterator;",
                    ordinal = 1
            )
    )
    private Iterator<ByteBufferBuilder.Result> allotrope$fastUploadSlices(
            List<ByteBufferBuilder.Result> slices,
            Operation<Iterator<ByteBufferBuilder.Result>> original,
            @Local(ordinal = 0) ByteBuffer dstBuf,
            @Local(ordinal = 0) StagedVertexBuffer.Draw draw
    ) {
        if (draw instanceof DirectSpanDrawAccess direct && direct.allotrope$hasDirectSpans()) {
            // dstBuf.position() was just set to draw.vertexOffset by vanilla right before this call.
            direct.allotrope$copyDirectSpansTo(MemoryUtil.memAddress(dstBuf));
            return Collections.emptyIterator();
        }
        int n = slices.size();
        if (n > 0 && dstBuf.isDirect()) {
            long dst = MemoryUtil.memAddress(dstBuf);
            for (int i = 0; i < n; i++) {
                ByteBuffer sb = slices.get(i).byteBuffer();
                int rem = sb.remaining();
                if (rem > 0) {
                    MemoryUtil.memCopy(MemoryUtil.memAddress(sb), dst, rem);
                    dst += rem;
                }
            }
            return Collections.emptyIterator();
        }
        return original.call(slices);
    }
}
