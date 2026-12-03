package dev.cpuc.engine.render;

import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.pipeline.BindGroupLayout;
import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.shaders.UniformType;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.cpuc.CpucClient;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

import java.util.Optional;

/**
 * Registers CPUC's native Minecraft 26.2 GLSL {@code #version 330} {@link RenderPipeline}s
 * via {@link RenderPipelines#register(RenderPipeline)}.
 * <p>
 * All GUI SDF pipelines strictly match {@code GuiRenderer}'s bound uniform blocks
 * ({@code Globals}, {@code DynamicTransforms}, {@code Projection}, {@code Sampler0})
 * and use standard {@code BufferBuilder} semantic attributes for zero GL/shader errors.
 */
public final class SdfRenderPipelines {

    /**
     * Unified SDF GUI vertex format using all 7 built-in {@code BufferBuilder} semantic attributes.
     */
    public static final VertexFormat SDF_VERTEX_FORMAT = VertexFormat.builder(0)
            .addAttribute(DefaultVertexFormat.POSITION_SEMANTIC_NAME, GpuFormat.RGB32_FLOAT)
            .addAttribute(DefaultVertexFormat.COLOR_SEMANTIC_NAME, GpuFormat.RGBA8_UNORM)
            .addAttribute(DefaultVertexFormat.UV0_SEMANTIC_NAME, GpuFormat.RG32_FLOAT)
            .addAttribute(DefaultVertexFormat.UV1_SEMANTIC_NAME, GpuFormat.RG16_SINT)
            .addAttribute(DefaultVertexFormat.UV2_SEMANTIC_NAME, GpuFormat.RG16_SINT)
            .addAttribute(DefaultVertexFormat.NORMAL_SEMANTIC_NAME, GpuFormat.RGBA8_SNORM)
            .addAttribute(DefaultVertexFormat.LINE_WIDTH_SEMANTIC_NAME, GpuFormat.R32_FLOAT)
            .build();

    public static final BindGroupLayout KAWASE_CONFIG_LAYOUT = BindGroupLayout.builder()
            .withUniform("KawaseConfig", UniformType.UNIFORM_BUFFER)
            .build();

    public static final RenderPipeline GLASS_PANEL = RenderPipelines.register(
            RenderPipeline.builder()
                    .withLocation(id("pipeline/glass_panel"))
                    .withVertexShader(id("core/glass_panel"))
                    .withFragmentShader(id("core/glass_panel"))
                    .withBindGroupLayout(BindGroupLayouts.GLOBALS)
                    .withBindGroupLayout(BindGroupLayouts.MATRICES_PROJECTION)
                    .withBindGroupLayout(BindGroupLayouts.SAMPLER0)
                    .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
                    .withDepthStencilState(Optional.empty())
                    .withCull(false)
                    .withVertexBinding(0, SDF_VERTEX_FORMAT)
                    .withPrimitiveTopology(PrimitiveTopology.QUADS)
                    .build()
    );

    public static final RenderPipeline SDF_RECT = RenderPipelines.register(
            RenderPipeline.builder()
                    .withLocation(id("pipeline/sdf_rect"))
                    .withVertexShader(id("core/sdf_rect"))
                    .withFragmentShader(id("core/sdf_rect"))
                    .withBindGroupLayout(BindGroupLayouts.MATRICES_PROJECTION)
                    .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
                    .withDepthStencilState(Optional.empty())
                    .withCull(false)
                    .withVertexBinding(0, SDF_VERTEX_FORMAT)
                    .withPrimitiveTopology(PrimitiveTopology.QUADS)
                    .build()
    );

    public static final RenderPipeline PRISM_CARD = RenderPipelines.register(
            RenderPipeline.builder()
                    .withLocation(id("pipeline/prism_card"))
                    .withVertexShader(id("core/prism_card"))
                    .withFragmentShader(id("core/prism_card"))
                    .withBindGroupLayout(BindGroupLayouts.MATRICES_PROJECTION)
                    .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
                    .withDepthStencilState(Optional.empty())
                    .withCull(false)
                    .withVertexBinding(0, SDF_VERTEX_FORMAT)
                    .withPrimitiveTopology(PrimitiveTopology.QUADS)
                    .build()
    );

    public static final RenderPipeline KAWASE_DOWN = RenderPipelines.register(
            RenderPipeline.builder()
                    .withLocation(id("pipeline/kawase_down"))
                    .withVertexShader(id("core/kawase_quad"))
                    .withFragmentShader(id("core/kawase_down"))
                    .withBindGroupLayout(BindGroupLayouts.IN_SAMPLER)
                    .withBindGroupLayout(KAWASE_CONFIG_LAYOUT)
                    .withColorTargetState(ColorTargetState.DEFAULT)
                    .withDepthStencilState(Optional.empty())
                    .withCull(false)
                    .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
                    .build()
    );

    public static final RenderPipeline KAWASE_UP = RenderPipelines.register(
            RenderPipeline.builder()
                    .withLocation(id("pipeline/kawase_up"))
                    .withVertexShader(id("core/kawase_quad"))
                    .withFragmentShader(id("core/kawase_up"))
                    .withBindGroupLayout(BindGroupLayouts.IN_SAMPLER)
                    .withBindGroupLayout(KAWASE_CONFIG_LAYOUT)
                    .withColorTargetState(ColorTargetState.DEFAULT)
                    .withDepthStencilState(Optional.empty())
                    .withCull(false)
                    .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
                    .build()
    );

    private SdfRenderPipelines() {
    }

    /**
     * Triggers static initialization and registers all CPUC pipelines with {@link RenderPipelines}
     * so Minecraft's {@code ShaderManager} precompiles them during resource load.
     */
    public static void init() {
        // Static fields are initialized and registered when this class is loaded.
        CpucClient.LOGGER.debug("[CPUC] Registered {} optical-glass & Kawase render pipelines", 5);
    }

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(CpucClient.MOD_ID, path);
    }
}
