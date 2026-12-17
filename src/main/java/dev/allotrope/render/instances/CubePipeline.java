package dev.allotrope.render.instances;

import com.mojang.blaze3d.pipeline.PipelineCache;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.ShaderSource;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import dev.allotrope.Allotrope;
import dev.allotrope.Modules;
import java.nio.ByteOrder;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.client.renderer.StagedVertexBuffer;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.client.renderer.pipeline.variant.EntityRenderPipelineVariant;
import net.minecraft.client.renderer.rendertype.PreparedRenderType;
import net.minecraft.resources.Identifier;

/**
 * One point in the shared staging buffer is one instance. At execution the game's sequential quad
 * index buffer supplies the 24 corner IDs for every box. No buffer survives the game's own fences.
 */
public final class CubePipeline extends RenderPipeline {
    public static final Identifier SHADER = Identifier.fromNamespaceAndPath("allotrope", "core/box");
    private static final Identifier ENTITY = Identifier.withDefaultNamespace("core/entity");
    private static final Map<RenderPipeline, CubePipeline> SUPPORTED = new IdentityHashMap<>();
    public static final VertexFormat FORMAT = VertexFormat.builder(1)
            .addAttribute("Position", GpuFormat.RGB32_FLOAT)
            .addAttribute("P1", GpuFormat.RGB32_FLOAT)
            .addAttribute("P2", GpuFormat.RGB32_FLOAT)
            .addAttribute("P3", GpuFormat.RGB32_FLOAT)
            .addAttribute("P4", GpuFormat.RGB32_FLOAT)
            .addAttribute("P5", GpuFormat.RGB32_FLOAT)
            .addAttribute("P6", GpuFormat.RGB32_FLOAT)
            .addAttribute("P7", GpuFormat.RGB32_FLOAT)
            .addAttribute("U", GpuFormat.RGBA32_FLOAT)
            .addAttribute("UV", GpuFormat.RGBA32_FLOAT)
            .addAttribute("VFlip", GpuFormat.RG32_FLOAT)
            .addAttribute("NX", GpuFormat.RGBA8_SNORM)
            .addAttribute("NY", GpuFormat.RGBA8_SNORM)
            .addAttribute("NZ", GpuFormat.RGBA8_SNORM)
            .addAttribute("Color", GpuFormat.RGBA8_UNORM)
            .addAttribute("Lights", GpuFormat.RGBA16_SINT)
            .build();

    private CubePipeline(RenderPipeline base) {
        super(Identifier.fromNamespaceAndPath("allotrope", base.getLocation().getPath()), shaders(base), base.getShaderDefines(),
                base.getBindGroupLayouts(), base.getColorTargetStates().toArray(ColorTargetState[]::new),
                base.getDepthStencilState(), base.getPolygonMode(), base.isCull(), new VertexFormat[]{FORMAT},
                base.getPrimitiveTopology(), base.pushConstantSize());
    }

    private static Map<ShaderType, Identifier> shaders(RenderPipeline base) {
        var shaders = new EnumMap<>(base.getShaders());
        shaders.put(ShaderType.VERTEX, SHADER);
        return shaders;
    }

    /** Rebuild the whitelist only after a successful resource reload. Never specialize an unfamiliar shader. */
    public static void install(PipelineCache cache) {
        SUPPORTED.clear();
        if (cache == null || ByteOrder.nativeOrder() != ByteOrder.LITTLE_ENDIAN
                || FORMAT.getVertexSize() != InstanceLimits.STRIDE || FORMAT.getStepRate() != 1) return;
        try {
            if (specialize(cache.shaderSource) == null) {
                Allotrope.LOG.info("[cube_instances] Unknown entity shader, keeping standard model rendering");
                return;
            }
            for (var variant : new EntityRenderPipelineVariant[]{EntityRenderPipelineVariant.CUTOUT,
                    EntityRenderPipelineVariant.CUTOUT_CULL, EntityRenderPipelineVariant.SOLID}) {
                RenderPipeline base = RenderPipelines.entity(new RenderPipelines.EntityParameters(variant, null));
                CubePipeline pipeline = new CubePipeline(base);
                if (cache.get(pipeline, RenderPassLayouts.COLOR_DEPTH.subpass(0)) != null) {
                    SUPPORTED.put(base, pipeline);
                }
            }
            Allotrope.LOG.info("[cube_instances] Compiled {} opaque pipelines", SUPPORTED.size());
        } catch (RuntimeException ex) {
            SUPPORTED.clear();
            Allotrope.LOG.warn("[cube_instances] Retaining standard model rendering", ex);
        }
    }

    public static CubePipeline forPipeline(RenderPipeline base) {
        return SUPPORTED.get(base);
    }

    public static String specialize(ShaderSource source) {
        String original = source.getShader(ENTITY, ShaderType.VERTEX);
        return BoxShader.specialize(original, Modules.SODIUM);
    }

    void draw(PreparedRenderType type, StagedVertexBuffer.ExecuteInfo info, RenderPass pass, int emitted) {
        var indices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
        GpuBuffer index = indices.getBuffer(), vertices = info.vertexBuffer();
        if (info.topology() != PrimitiveTopology.POINTS || info.firstIndex() != 0 || info.customIndexBuffer() != null
                || !indices.hasStorage(InstanceLimits.INDICES) || index == null || vertices == null
                || index.isClosed() || vertices.isClosed() || (index.usage() & GpuBuffer.USAGE_INDEX) == 0
                || (vertices.usage() & GpuBuffer.USAGE_VERTEX) == 0
                || !InstanceLimits.fits(info.baseVertex(), info.indexCount(), emitted, vertices.size(), indices.type().bytes, index.size())) {
            throw new IllegalStateException("Invalid cuboid draw range: base=" + info.baseVertex()
                    + " points=" + info.indexCount() + " emitted=" + emitted);
        }
        var slice = vertices.slice((long) info.baseVertex() * InstanceLimits.STRIDE, (long) emitted * InstanceLimits.STRIDE);
        pass.setPipeline(RenderSystem.getCompiledPipeline(this, pass.activeSubpass()));
        RenderSystem.bindDefaultUniforms(pass);
        pass.setUniform("DynamicTransforms", type.dynamicTransforms());
        for (var texture : type.textures()) {
            pass.setUniform(texture.name(), texture.textureView(), texture.sampler());
        }
        pass.setVertexBuffer(0, slice);
        pass.setIndexBuffer(index, indices.type());
        pass.drawIndexed(InstanceLimits.INDICES, emitted, 0, 0, 0);
    }
}
