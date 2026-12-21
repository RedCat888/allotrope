package dev.allotrope.render.instances;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import dev.allotrope.mixin.model_cache.BufferBuilderAccess;
import java.util.function.Function;
import net.minecraft.client.renderer.StagedVertexBuffer;
import net.minecraft.client.renderer.feature.RenderTypeFeatureRenderer;
import net.minecraft.client.renderer.oit.OitStage;
import net.minecraft.client.renderer.rendertype.PreparedRenderType;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.lwjgl.system.MemoryUtil;

/** Each contiguous run gets its own draw and independent emitted count. Splitting never reorders models. */
public final class CubeBatch implements Function<OitStage, RenderPipeline> {
    public static final int MAX_BOXES = InstanceLimits.MAX_BOXES;
    private final RenderType type;
    private final CubePipeline pipeline;
    private final StagedVertexBuffer staging;
    private final StagedVertexBuffer.Draw draw;
    private int emitted;
    private boolean directMode;

    public CubeBatch(RenderTypeFeatureRenderer.Group group, RenderType type, CubePipeline pipeline) {
        this.type = type;
        this.pipeline = pipeline;
        this.staging = group.stagedBuffer;
        PreparedRenderType base = type.prepare();
        RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS).getBuffer(InstanceLimits.INDICES);
        draw = staging.appendDraw(CubePipeline.FORMAT, PrimitiveTopology.POINTS);
        group.draws.add(draw);
        group.drawRenderTypes.add(new PreparedRenderType(base.name(), this, base.dynamicTransforms(), base.textures()));
    }

    public boolean accepts(RenderType next, CubeModel model) {
        return !directMode && type == next && model.maxBoxes() <= InstanceLimits.MAX_BOXES - emitted;
    }

    public boolean acceptsBoxes(RenderType next, int boxes) {
        return !directMode && type == next && boxes <= InstanceLimits.MAX_BOXES - emitted;
    }

    public int remainingBoxes() {
        return InstanceLimits.MAX_BOXES - emitted;
    }

    public boolean sameType(RenderType next) {
        return type == next;
    }

    public void appendPrecomputed(long srcPtr, int boxes) {
        if (boxes <= 0) return;
        var builder = (BufferBuilderAccess) staging.getVertexBuilder(draw);
        if (!acceptsBoxes(type, boxes) || !builder.allotrope$building() || builder.allotrope$elementsToFill() != 0
                || builder.allotrope$format() != CubePipeline.FORMAT || builder.allotrope$vertexSize() != InstanceLimits.STRIDE
                || builder.allotrope$vertices() != emitted) {
            throw new IllegalStateException("Unexpected staged instance builder");
        }
        int bytes = boxes * InstanceLimits.STRIDE;
        long dst = builder.allotrope$buffer().reserve(bytes);
        MemoryUtil.memCopy(srcPtr, dst, bytes);
        builder.allotrope$setVertices(builder.allotrope$vertices() + boxes);
        builder.allotrope$setVertexPointer(dst + bytes - InstanceLimits.STRIDE);
        emitted += boxes;
        if (CubeModel.STATS) {
            CubeModel.models++;
            CubeModel.boxes += boxes;
        }
    }

    /**
     * Appends {@code count} precomputed spans [{@code start} .. {@code start + count}) totalling {@code totalBoxes}.
     * When the draw has not used {@code BufferBuilder} yet, attaches spans directly to {@link DirectSpanDrawAccess}
     * for zero-copy streaming straight into the mapped GPU staging buffer during {@code StagedVertexBuffer.upload()}.
     */
    public void appendSpans(long[] ptrs, int[] boxes, int start, int count, int totalBoxes) {
        if (totalBoxes <= 0 || count <= 0) return;
        if ((emitted == 0 || directMode)
                && totalBoxes <= InstanceLimits.MAX_BOXES - emitted
                && draw instanceof DirectSpanDrawAccess direct) {
            directMode = true;
            direct.allotrope$appendDirectSpans(ptrs, boxes, start, count, totalBoxes, InstanceLimits.STRIDE);
            emitted += totalBoxes;
            if (CubeModel.STATS) {
                CubeModel.models += count;
                CubeModel.boxes += totalBoxes;
            }
            return;
        }
        var builder = (BufferBuilderAccess) staging.getVertexBuilder(draw);
        if (!acceptsBoxes(type, totalBoxes) || !builder.allotrope$building() || builder.allotrope$elementsToFill() != 0
                || builder.allotrope$format() != CubePipeline.FORMAT || builder.allotrope$vertexSize() != InstanceLimits.STRIDE
                || builder.allotrope$vertices() != emitted) {
            throw new IllegalStateException("Unexpected staged instance builder");
        }
        int totalBytes = totalBoxes * InstanceLimits.STRIDE;
        long dst = builder.allotrope$buffer().reserve(totalBytes);
        long cur = dst;
        int end = start + count;
        for (int i = start; i < end; i++) {
            int bytes = boxes[i] * InstanceLimits.STRIDE;
            MemoryUtil.memCopy(ptrs[i], cur, bytes);
            cur += bytes;
        }
        builder.allotrope$setVertices(builder.allotrope$vertices() + totalBoxes);
        builder.allotrope$setVertexPointer(dst + totalBytes - InstanceLimits.STRIDE);
        emitted += totalBoxes;
        if (CubeModel.STATS) {
            CubeModel.models += count;
            CubeModel.boxes += totalBoxes;
        }
    }

    public void emit(net.minecraft.client.model.Model<?> rawModel, CubeModel model, PoseStack stack, int tint, int overlay, int light) {
        var builder = (BufferBuilderAccess) staging.getVertexBuilder(draw);
        if (!accepts(type, model) || !builder.allotrope$building() || builder.allotrope$elementsToFill() != 0
                || builder.allotrope$format() != CubePipeline.FORMAT || builder.allotrope$vertexSize() != InstanceLimits.STRIDE
                || builder.allotrope$vertices() != emitted) {
            throw new IllegalStateException("Unexpected staged instance builder");
        }
        emitted += CubeCache.emitOrReplay(rawModel, model, type, builder, stack, tint, overlay, light);
    }

    public void execute(PreparedRenderType prepared, StagedVertexBuffer.ExecuteInfo info, RenderPass pass) {
        pipeline.draw(prepared, info, pass, emitted);
        if (CubeModel.STATS) CubeModel.draws++;
    }

    @Override
    public RenderPipeline apply(OitStage stage) {
        if (stage != null) throw new IllegalStateException("Unexpected translucent box draw");
        return pipeline;
    }
}
