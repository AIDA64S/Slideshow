package org.teacon.slides.texture;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.oit.OitStage;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.client.renderer.pipeline.variant.EntityRenderPipelineVariant;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;
import org.teacon.slides.Slideshow;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

public final class SlideRenderTypes {
    /**
     * BSL's block-entity shader clamps vertex alpha below 0.1 to 1.0, making
     * faint slides fully opaque, and passes color.a as the smooth-lighting
     * factor, scaling brightness by alpha squared. To avoid that, translucent
     * slides use dedicated copies of the vanilla translucent entity pipeline:
     * normal alpha values are mapped to the entity translucent program, while
     * faint values below 0.1 use the hand program whose BSL alpha test is
     * relaxed to 0.005 and keeps full smooth lighting.
     */
    public static final int LOW_ALPHA_THRESHOLD = 26;

    private static final String NORMAL_PIPELINE_NAME = "entity_translucent_cull_slideshow";
    private static final String LOW_ALPHA_PIPELINE_NAME = "entity_translucent_cull_slideshow_low_alpha";

    private static boolean initialized;
    private static boolean irisPresent;
    private static boolean customPipelinesReady;
    private static PipelineSet normalPipelines;
    private static PipelineSet lowAlphaPipelines;

    private SlideRenderTypes() {
    }

    public static void init() {
        if (initialized) {
            return;
        }
        initialized = true;
        irisPresent = FabricLoader.getInstance().isModLoaded("iris");
        if (!irisPresent) {
            return;
        }
        try {
            normalPipelines = createPipelineSet(NORMAL_PIPELINE_NAME,
                    "ENTITIES_TRANSLUCENT", "ENTITIES_TRANSLUCENT");
            lowAlphaPipelines = createPipelineSet(LOW_ALPHA_PIPELINE_NAME,
                    "HAND_TRANSLUCENT", "HAND_TRANSLUCENT");
            customPipelinesReady = normalPipelines != null && lowAlphaPipelines != null;
        } catch (Throwable t) {
            Slideshow.LOGGER.warn("Failed to initialize slideshow render pipelines, falling back", t);
            customPipelinesReady = false;
        }
        if (!customPipelinesReady) {
            normalPipelines = null;
            lowAlphaPipelines = null;
        }
    }

    public static boolean isLowAlpha(int alpha) {
        return alpha < LOW_ALPHA_THRESHOLD;
    }

    public static RenderType translucent(Identifier texture) {
        if (!initialized) {
            init();
        }
        if (!irisPresent) {
            return RenderTypes.entityTranslucentCull(texture);
        }
        if (!customPipelinesReady) {
            return RenderTypes.eyes(texture);
        }
        return createRenderType(texture, normalPipelines.provider(), "slideshow_translucent");
    }

    public static RenderType lowAlpha(Identifier texture) {
        if (!initialized) {
            init();
        }
        if (!irisPresent) {
            return RenderTypes.entityTranslucentCull(texture);
        }
        if (!customPipelinesReady) {
            return RenderTypes.eyes(texture);
        }
        return createRenderType(texture, lowAlphaPipelines.provider(), "slideshow_translucent_low_alpha");
    }

    public static RenderType opaque(Identifier texture) {
        return RenderTypes.entityCutoutCull(texture);
    }

    private static RenderType createRenderType(Identifier texture, Function<OitStage, RenderPipeline> provider,
                                               String name) {
        RenderSetup setup = RenderSetup.builder(provider)
                .withTexture("Sampler0", texture)
                .useLightmap()
                .useOverlay()
                .affectsCrumbling()
                .sortOnUpload()
                .setOutline(RenderSetup.OutlineProperty.AFFECTS_OUTLINE)
                .createRenderSetup();
        return RenderType.create(name, setup);
    }

    private record PipelineSet(Function<OitStage, RenderPipeline> provider) {
    }

    private static PipelineSet createPipelineSet(String pipelineName, String shaderKeyName,
                                                 String irisProgramName) {
        RenderPipeline nonOit = createPipeline(pipelineName, null);
        Map<OitStage, RenderPipeline> oitStages = new EnumMap<>(OitStage.class);
        List<RenderPipeline> allPipelines = new ArrayList<>();
        allPipelines.add(nonOit);
        for (OitStage stage : OitStage.values()) {
            RenderPipeline pipeline = createPipeline(pipelineName, stage);
            oitStages.put(stage, pipeline);
            allPipelines.add(pipeline);
        }
        if (!assignIrisPipelines(allPipelines, shaderKeyName, irisProgramName)) {
            return null;
        }
        return new PipelineSet(stage -> stage == null ? nonOit : oitStages.get(stage));
    }

    private static RenderPipeline createPipeline(String pipelineName, OitStage oitStage) {
        EntityRenderPipelineVariant variant = EntityRenderPipelineVariant.TRANSLUCENT_CULL;
        RenderPipeline.Builder builder = RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
                .withBindGroupLayout(BindGroupLayouts.PROJECTION)
                .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
                .withBindGroupLayout(BindGroupLayouts.FOG)
                .withVertexShader("core/entity")
                .withFragmentShader("core/entity")
                .withVertexBinding(0, DefaultVertexFormat.ENTITY)
                .withPrimitiveTopology(PrimitiveTopology.QUADS)
                .withBindGroupLayout(BindGroupLayouts.SAMPLER0);
        switch (variant.lighting()) {
            case NONE -> builder.withShaderDefine("NO_CARDINAL_LIGHTING");
            case DEFAULT -> builder.withBindGroupLayout(BindGroupLayouts.LIGHTING);
            case PER_FACE -> builder.withBindGroupLayout(BindGroupLayouts.LIGHTING)
                    .withShaderDefine("PER_FACE_LIGHTING");
        }
        if (variant.hasAlphaCutout()) {
            builder.withShaderDefine("ALPHA_CUTOUT", RenderPipelines.ALPHA_CUTOUT_THRESHOLD_DEFAULT);
        }
        if (!variant.hasBackFaceCulling()) {
            builder.withCull(false);
        }
        if (variant.hasGlint()) {
            builder.withSnippet(RenderPipelines.GLINT_SNIPPET);
        }
        if (variant.applyTextureMatrix()) {
            builder.withShaderDefine("APPLY_TEXTURE_MATRIX");
        }
        if (variant.dissolve()) {
            builder.withShaderDefine("DISSOLVE")
                    .withBindGroupLayout(BindGroupLayouts.DISSOLVE_MASK_SAMPLER);
        }
        return RenderPipelines.finishDynamicPipeline(builder, pipelineName,
                variant.supportsOit(), oitStage,
                b -> {
                    b.withColorTargetState(variant.nonOitColorTargetState());
                    b.withDepthStencilState(variant.nonOitDepthStencilState());
                },
                b -> {
                    if (variant.additive()) {
                        b.withShaderDefine("OIT_ADDITIVE");
                    }
                },
                null,
                b -> {
                    if (variant.hasOverlay()) {
                        b.withBindGroupLayout(BindGroupLayouts.SAMPLER1);
                    } else {
                        b.withShaderDefine("NO_OVERLAY");
                    }
                    if (variant.isEmissive()) {
                        b.withShaderDefine("EMISSIVE");
                    } else {
                        b.withBindGroupLayout(BindGroupLayouts.SAMPLER2);
                    }
                },
                null);
    }

    @SuppressWarnings("JavaReflectionInvocation")
    private static boolean assignIrisPipelines(List<RenderPipeline> pipelines, String shaderKeyName,
                                               String irisProgramName) {
        try {
            Class<?> irisPipelinesClass = Class.forName("net.irisshaders.iris.pipeline.IrisPipelines");
            Class<?> shaderKeyClass = Class.forName("net.irisshaders.iris.pipeline.programs.ShaderKey");
            Object shaderKey = shaderKeyClass.getField(shaderKeyName).get(null);
            Method assign = irisPipelinesClass.getMethod("assignPipeline", RenderPipeline.class, shaderKeyClass);
            for (RenderPipeline pipeline : pipelines) {
                assign.invoke(null, pipeline, shaderKey);
            }
            return true;
        } catch (Throwable ignored) {
            // Fall back to the public Iris API when internals change.
        }
        try {
            Class<?> apiClass = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
            Object api = apiClass.getMethod("getInstance").invoke(null);
            Class<?> programClass = Class.forName("net.irisshaders.iris.api.v0.IrisProgram");
            Object irisProgram = null;
            for (Object constant : programClass.getEnumConstants()) {
                if (constant instanceof Enum<?> value && irisProgramName.equals(value.name())) {
                    irisProgram = constant;
                    break;
                }
            }
            if (irisProgram == null) {
                return false;
            }
            Method assign = apiClass.getMethod("assignPipeline", RenderPipeline.class, programClass);
            for (RenderPipeline pipeline : pipelines) {
                assign.invoke(api, pipeline, irisProgram);
            }
            return true;
        } catch (Throwable t) {
            Slideshow.LOGGER.warn("Failed to assign slideshow render pipeline to Iris", t);
            return false;
        }
    }
}
