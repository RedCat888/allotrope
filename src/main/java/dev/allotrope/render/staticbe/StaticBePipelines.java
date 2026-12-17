package dev.allotrope.render.staticbe;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import dev.allotrope.Allotrope;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.Nullable;

/**
 * Vertex formats, shader sources and derived {@link RenderPipeline} twins for GPU-resident static block-entity
 * geometry. Each static pipeline mirrors the vanilla {@link RenderType}'s fragment shader, defines, blend/depth/cull
 * state and bind groups verbatim, swapping only the vertex shader to add {@code ModelOffset} (from
 * {@code DynamicTransforms}) and the exact per-BE {@code BlockCenter} view-distance cutoff.
 */
public final class StaticBePipelines {
    public static final Identifier STATIC_BE_VSH = Identifier.fromNamespaceAndPath("allotrope", "core/static_be");
    public static final Identifier STATIC_TEXT_VSH = Identifier.fromNamespaceAndPath("allotrope", "core/static_text");

    private static final Identifier VANILLA_ENTITY_VSH = Identifier.withDefaultNamespace("core/entity");
    private static final Identifier VANILLA_TEXT_VSH = Identifier.withDefaultNamespace("core/text");

    /** 40 bytes: {@link DefaultVertexFormat#ENTITY} (36B) + {@code BlockCenter} (4B: lx, ly, lz, viewDist). */
    public static final VertexFormat STATIC_ENTITY_FORMAT = VertexFormat.builder(0)
            .addAttribute("Position", GpuFormat.RGB32_FLOAT)
            .addAttribute("Color", GpuFormat.RGBA8_UNORM)
            .addAttribute("UV0", GpuFormat.RG32_FLOAT)
            .addAttribute("UV1", GpuFormat.RG16_SINT)
            .addAttribute("UV2", GpuFormat.RG16_SINT)
            .addAttribute("Normal", GpuFormat.RGBA8_SNORM)
            .addAttribute("BlockCenter", GpuFormat.RGBA8_UINT)
            .build();

    /** 32 bytes: {@link DefaultVertexFormat#POSITION_TEX_LIGHTMAP_COLOR} (28B) + {@code BlockCenter} (4B). */
    public static final VertexFormat STATIC_TEXT_FORMAT = VertexFormat.builder(0)
            .addAttribute("Position", GpuFormat.RGB32_FLOAT)
            .addAttribute("UV0", GpuFormat.RG32_FLOAT)
            .addAttribute("UV2", GpuFormat.RG16_SINT)
            .addAttribute("Color", GpuFormat.RGBA8_UNORM)
            .addAttribute("BlockCenter", GpuFormat.RGBA8_UINT)
            .build();

    private static final String STATIC_BE_SOURCE = loadResource("/assets/allotrope/shaders/core/static_be.vsh");
    private static final String STATIC_TEXT_SOURCE = loadResource("/assets/allotrope/shaders/core/static_text.vsh");

    private static final IdentityHashMap<RenderType, @Nullable StaticPipelineInfo> BY_RENDER_TYPE = new IdentityHashMap<>();
    private static final IdentityHashMap<RenderPipeline, @Nullable RenderPipeline> STATIC_TWINS = new IdentityHashMap<>();

    public record StaticPipelineInfo(
            RenderPipeline staticPipeline,
            VertexFormat baseFormat,
            int baseVertexSize,
            int packedVertexSize,
            boolean isText
    ) {
    }

    private StaticBePipelines() {
    }

    /** Supplies Allotrope shader sources directly so they load identically with or without Fabric API. */
    public static @Nullable String getShaderSource(Identifier id, ShaderType type) {
        if (type != ShaderType.VERTEX || !"allotrope".equals(id.getNamespace())) {
            return null;
        }
        if (STATIC_BE_VSH.equals(id)) {
            return STATIC_BE_SOURCE;
        }
        if (STATIC_TEXT_VSH.equals(id)) {
            return STATIC_TEXT_SOURCE;
        }
        return null;
    }

    /** Returns the derived static pipeline info for a supported solid entity or sign-text RenderType, or null. */
    public static @Nullable StaticPipelineInfo forRenderType(RenderType renderType) {
        if (BY_RENDER_TYPE.containsKey(renderType)) {
            return BY_RENDER_TYPE.get(renderType);
        }
        StaticPipelineInfo info = resolve(renderType);
        BY_RENDER_TYPE.put(renderType, info);
        return info;
    }

    private static @Nullable StaticPipelineInfo resolve(RenderType renderType) {
        if (renderType.isOutline()) {
            return null;
        }
        RenderPipeline base = renderType.nonOitPipeline;
        if (base == null || base.getPrimitiveTopology() != PrimitiveTopology.QUADS) {
            return null;
        }
        Identifier vsh = base.getShaders().get(ShaderType.VERTEX);
        VertexFormat baseFormat = base.getVertexFormatBinding(0);
        if (baseFormat == null) {
            return null;
        }
        boolean isEntity = VANILLA_ENTITY_VSH.equals(vsh) && baseFormat.equals(DefaultVertexFormat.ENTITY)
                && !renderType.sortOnUpload()
                && (!renderType.hasBlending() || renderType.forceSolidModelPhase());
        boolean isText = VANILLA_TEXT_VSH.equals(vsh) && baseFormat.equals(DefaultVertexFormat.POSITION_TEX_LIGHTMAP_COLOR);
        if (!isEntity && !isText) {
            return null;
        }
        Identifier staticVsh = isEntity ? STATIC_BE_VSH : STATIC_TEXT_VSH;
        VertexFormat staticFormat = isEntity ? STATIC_ENTITY_FORMAT : STATIC_TEXT_FORMAT;
        RenderPipeline twin = STATIC_TWINS.computeIfAbsent(base, p -> buildTwin(p, staticVsh, staticFormat));
        return new StaticPipelineInfo(twin, baseFormat, baseFormat.getVertexSize(), staticFormat.getVertexSize(), isText);
    }

    private static RenderPipeline buildTwin(RenderPipeline base, Identifier staticVsh, VertexFormat staticFormat) {
        Map<ShaderType, Identifier> shaders = new EnumMap<>(base.getShaders());
        shaders.put(ShaderType.VERTEX, staticVsh);

        List<@Nullable ColorTargetState> colorList = base.getColorTargetStates();
        ColorTargetState[] colorTargets = new ColorTargetState[8];
        for (int i = 0; i < colorList.size() && i < colorTargets.length; i++) {
            colorTargets[i] = colorList.get(i);
        }

        List<@Nullable VertexFormat> bindingsList = base.getVertexFormatBindings();
        VertexFormat[] bindings = new VertexFormat[bindingsList.size()];
        for (int i = 0; i < bindingsList.size(); i++) {
            bindings[i] = i == 0 ? staticFormat : bindingsList.get(i);
        }

        RenderPipeline.Snippet snippet = new RenderPipeline.Snippet(
                shaders,
                Optional.of(base.getShaderDefines()),
                Optional.of(List.copyOf(base.getBindGroupLayouts())),
                colorTargets,
                colorList.size(),
                Optional.ofNullable(base.getDepthStencilState()),
                Optional.of(base.getPolygonMode()),
                Optional.of(base.isCull()),
                bindings,
                Optional.of(base.getPrimitiveTopology()),
                base.pushConstantSize()
        );

        Identifier loc = Identifier.fromNamespaceAndPath("allotrope", "static_be/" + base.getLocation().getPath());
        return RenderPipeline.builder(snippet).withLocation(loc).build();
    }

    private static String loadResource(String path) {
        try (InputStream in = StaticBePipelines.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("Missing bundled shader resource: " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            Allotrope.LOG.error("[static_be] failed to load shader {}", path, e);
            throw new RuntimeException(e);
        }
    }
}
