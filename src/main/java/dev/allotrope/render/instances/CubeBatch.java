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
    private final RenderType type;
    private final CubePipeline pipeline;
    private final StagedVertexBuffer staging;
    private final StagedVertexBuffer.Draw draw;
    private int emitted;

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
        return type == next && model.maxBoxes() <= InstanceLimits.MAX_BOXES - emitted;
    }

    public boolean acceptsBoxes(RenderType next, int boxes) {
        return type == next && boxes <= InstanceLimits.MAX_BOXES - emitted;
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
