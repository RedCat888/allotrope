package dev.allotrope.render.staticbe;

import static org.junit.jupiter.api.Assertions.*;

import com.mojang.blaze3d.pipeline.GlslCompiler;
import com.mojang.blaze3d.pipeline.ShaderSource;
import com.mojang.renderpearl.api.device.DeviceFeatures;
import com.mojang.renderpearl.api.device.DeviceInfo;
import com.mojang.renderpearl.api.device.DeviceType;
import com.mojang.renderpearl.api.device.HintsAndWorkarounds;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.renderer.ShaderDefines;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

class StaticBeTest {
    @Test
    void vertexFormatsHaveExpectedSizeAndAlignment() {
        assertEquals(40, StaticBePipelines.STATIC_ENTITY_FORMAT.getVertexSize());
        assertNotNull(StaticBePipelines.STATIC_ENTITY_FORMAT.getElement("Position"));
        assertNotNull(StaticBePipelines.STATIC_ENTITY_FORMAT.getElement("Color"));
        assertNotNull(StaticBePipelines.STATIC_ENTITY_FORMAT.getElement("UV0"));
        assertNotNull(StaticBePipelines.STATIC_ENTITY_FORMAT.getElement("UV1"));
        assertNotNull(StaticBePipelines.STATIC_ENTITY_FORMAT.getElement("UV2"));
        assertNotNull(StaticBePipelines.STATIC_ENTITY_FORMAT.getElement("Normal"));
        assertNotNull(StaticBePipelines.STATIC_ENTITY_FORMAT.getElement("BlockCenter"));
        assertEquals(36, StaticBePipelines.STATIC_ENTITY_FORMAT.getElement("BlockCenter").offset());

        assertEquals(32, StaticBePipelines.STATIC_TEXT_FORMAT.getVertexSize());
        assertNotNull(StaticBePipelines.STATIC_TEXT_FORMAT.getElement("Position"));
        assertNotNull(StaticBePipelines.STATIC_TEXT_FORMAT.getElement("UV0"));
        assertNotNull(StaticBePipelines.STATIC_TEXT_FORMAT.getElement("UV2"));
        assertNotNull(StaticBePipelines.STATIC_TEXT_FORMAT.getElement("Color"));
        assertNotNull(StaticBePipelines.STATIC_TEXT_FORMAT.getElement("BlockCenter"));
        assertEquals(28, StaticBePipelines.STATIC_TEXT_FORMAT.getElement("BlockCenter").offset());
    }

    @Test
    void shaderSourcesLoadForAllotropeOnly() {
        String be = StaticBePipelines.getShaderSource(StaticBePipelines.STATIC_BE_VSH, ShaderType.VERTEX);
        String text = StaticBePipelines.getShaderSource(StaticBePipelines.STATIC_TEXT_VSH, ShaderType.VERTEX);
        assertNotNull(be);
        assertNotNull(text);
        assertTrue(be.contains("ModelOffset"));
        assertTrue(be.contains("BlockCenter"));
        assertTrue(text.contains("ModelOffset"));
        assertTrue(text.contains("BlockCenter"));
        assertNull(StaticBePipelines.getShaderSource(StaticBePipelines.STATIC_BE_VSH, ShaderType.FRAGMENT));
        assertNull(StaticBePipelines.getShaderSource(Identifier.withDefaultNamespace("core/entity"), ShaderType.VERTEX));
    }

    @Test
    void shadersCompileToSpirvWithVanillaIncludes() throws Exception {
        ShaderSource source = new ClasspathShaderSource();
        DeviceInfo fakeDevice = new DeviceInfo(
                "test", "test", "test", false, "test", 1.0F,
                null,
                new DeviceFeatures(false, false, false, false, false, false, false, false, false),
                Set.of(),
                new HintsAndWorkarounds(false, false, false, false),
                DeviceType.CPU
        );
        try (GlslCompiler compiler = new GlslCompiler(); source) {
            // Test all vanilla entity shader define combinations on static_be.vsh
            ShaderDefines[] beCombos = {
                    ShaderDefines.EMPTY,
                    ShaderDefines.builder().define("PER_FACE_LIGHTING").build(),
                    ShaderDefines.builder().define("NO_CARDINAL_LIGHTING").build(),
                    ShaderDefines.builder().define("NO_OVERLAY").define("EMISSIVE").build(),
                    ShaderDefines.builder().define("APPLY_TEXTURE_MATRIX").define("GLINT").build(),
            };
            String beSrc = StaticBePipelines.getShaderSource(StaticBePipelines.STATIC_BE_VSH, ShaderType.VERTEX);
            for (ShaderDefines defs : beCombos) {
                ByteBuffer spv = compiler.compileToSpv("allotrope:core/static_be", beSrc, ShaderType.VERTEX, defs, source, fakeDevice);
                assertNotNull(spv);
                assertTrue(spv.remaining() > 100, "SPIR-V output unexpectedly small for " + defs);
                // SPIR-V magic number 0x07230203
                assertEquals(0x07230203, spv.getInt(0));
                MemoryUtil.memFree(spv);
            }

            // Test vanilla text shader define combinations on static_text.vsh
            ShaderDefines[] textCombos = {
                    ShaderDefines.EMPTY,
                    ShaderDefines.builder().define("AFFECTED_BY_FOG_AND_LIGHT").build(),
                    ShaderDefines.builder().define("AFFECTED_BY_FOG_AND_LIGHT").define("IS_GRAYSCALE").build(),
            };
            String textSrc = StaticBePipelines.getShaderSource(StaticBePipelines.STATIC_TEXT_VSH, ShaderType.VERTEX);
            for (ShaderDefines defs : textCombos) {
                ByteBuffer spv = compiler.compileToSpv("allotrope:core/static_text", textSrc, ShaderType.VERTEX, defs, source, fakeDevice);
                assertNotNull(spv);
                assertTrue(spv.remaining() > 100, "SPIR-V output unexpectedly small for " + defs);
                assertEquals(0x07230203, spv.getInt(0));
                MemoryUtil.memFree(spv);
            }
        }
    }

    @Test
    void sectionDistanceCullMatchesVanillaExactSphere() {
        StaticBeRenderer.SectionDraw dummyDraw = new StaticBeRenderer.SectionDraw(
                null, null, null, 6, 0, null);
        // Chests at x in [0..15], y in [71..74], z in [16..30], viewDistance = 64
        StaticBeRenderer.SectionEntry entry = new StaticBeRenderer.SectionEntry(
                0L, new Object(), 0, 64, 16,
                0.5, 71.5, 16.5,
                15.5, 74.5, 30.5,
                64.0 * 64.0,
                null,
                new StaticBeRenderer.SectionDraw[]{dummyDraw},
                null, null, null, false, Long.MAX_VALUE, false, false, 100
        );
        // Camera from chests scenario: (0, 95, -46)
        // Closest point in box is (0.5, 74.5, 16.5): dx=0.5, dy=-20.5, dz=62.5 -> distSq = 0.25 + 420.25 + 3906.25 = 4326.75 >= 4096
        assertFalse(entry.isWithinDistance(0.0, 95.0, -46.0));
        // Double check against vanilla Vec3.closerThan for every corner
        assertFalse(new Vec3(0.5, 74.5, 16.5).closerThan(new Vec3(0.0, 95.0, -46.0), 64.0));

        // Camera slightly closer: (0, 95, -43) -> dz = 59.5 -> 0.25 + 420.25 + 3540.25 = 3960.75 < 4096
        assertTrue(entry.isWithinDistance(0.0, 95.0, -43.0));
        assertTrue(new Vec3(0.5, 74.5, 16.5).closerThan(new Vec3(0.0, 95.0, -43.0), 64.0));
    }

    @Test
    void derivedStaticPipelinesMatchVanillaRenderTypes() {
        RenderType chestRt = RenderTypes.entityCutoutCull(Sheets.CHEST_SHEET);
        StaticBePipelines.StaticPipelineInfo chestInfo = StaticBePipelines.forRenderType(chestRt);
        assertNotNull(chestInfo);
        assertFalse(chestInfo.isText());
        assertEquals(36, chestInfo.baseVertexSize());
        assertEquals(40, chestInfo.packedVertexSize());
        assertEquals(StaticBePipelines.STATIC_BE_VSH, chestInfo.staticPipeline().getShaders().get(ShaderType.VERTEX));
        assertTrue(chestInfo.staticPipeline().isCull());
        assertEquals("0.1", chestInfo.staticPipeline().getShaderDefines().values().get("ALPHA_CUTOUT"));
        assertSame(chestInfo, StaticBePipelines.forRenderType(chestRt));

        RenderType shulkerRt = RenderTypes.entityCutout(Sheets.SHULKER_SHEET);
        StaticBePipelines.StaticPipelineInfo shulkerInfo = StaticBePipelines.forRenderType(shulkerRt);
        assertNotNull(shulkerInfo);
        assertFalse(shulkerInfo.staticPipeline().isCull());
        assertTrue(shulkerInfo.staticPipeline().getShaderDefines().flags().contains("PER_FACE_LIGHTING"));

        RenderType potRt = RenderTypes.entitySolid(Sheets.DECORATED_POT_SHEET);
        StaticBePipelines.StaticPipelineInfo potInfo = StaticBePipelines.forRenderType(potRt);
        assertNotNull(potInfo);
        assertTrue(potInfo.staticPipeline().isCull());
        assertNull(potInfo.staticPipeline().getShaderDefines().values().get("ALPHA_CUTOUT"));

        RenderType skullRt = RenderTypes.entityCutoutZOffset(Identifier.withDefaultNamespace("textures/entity/skeleton/skeleton.png"));
        StaticBePipelines.StaticPipelineInfo skullInfo = StaticBePipelines.forRenderType(skullRt);
        assertNotNull(skullInfo);
        assertFalse(skullInfo.isText());

        RenderType signTextRt = RenderTypes.textPolygonOffset(Identifier.withDefaultNamespace("textures/font/ascii.png"));
        StaticBePipelines.StaticPipelineInfo textInfo = StaticBePipelines.forRenderType(signTextRt);
        assertNotNull(textInfo);
        assertTrue(textInfo.isText());
        assertEquals(28, textInfo.baseVertexSize());
        assertEquals(32, textInfo.packedVertexSize());
        assertEquals(StaticBePipelines.STATIC_TEXT_VSH, textInfo.staticPipeline().getShaders().get(ShaderType.VERTEX));
        assertTrue(textInfo.staticPipeline().getShaderDefines().flags().contains("AFFECTED_BY_FOG_AND_LIGHT"));

        // Translucent entity render types must be rejected (require OIT / quad sorting)
        assertNull(StaticBePipelines.forRenderType(RenderTypes.entityTranslucent(Sheets.CHEST_SHEET)));
        // See-through text must be rejected (no depth/light/fog, separate pass)
        assertNull(StaticBePipelines.forRenderType(RenderTypes.textSeeThrough(Identifier.withDefaultNamespace("textures/font/ascii.png"))));
    }

    private static final class ClasspathShaderSource implements ShaderSource {
        private final Map<Identifier, CachedIncludeSource> includes = new HashMap<>();

        @Override
        public String getShader(Identifier id, ShaderType type) {
            return StaticBePipelines.getShaderSource(id, type);
        }

        @Override
        public CachedIncludeSource getInclude(Identifier id) {
            return includes.computeIfAbsent(id, key -> {
                String path = "/assets/" + key.getNamespace() + "/shaders/include/" + key.getPath();
                try (InputStream in = StaticBeTest.class.getResourceAsStream(path)) {
                    if (in == null) {
                        return null;
                    }
                    return CachedIncludeSource.create(key, new String(in.readAllBytes(), StandardCharsets.UTF_8));
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            });
        }

        @Override
        public void close() {
            includes.values().forEach(s -> {
                if (s != null) {
                    s.close();
                }
            });
            includes.clear();
        }
    }
}
