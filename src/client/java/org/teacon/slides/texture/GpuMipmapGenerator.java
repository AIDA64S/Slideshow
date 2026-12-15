package org.teacon.slides.texture;

import com.mojang.blaze3d.pipeline.PipelineBuilder;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.ShaderSource;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.resources.Identifier;
import org.joml.Vector4f;
import org.jspecify.annotations.NullMarked;
import org.teacon.slides.Slideshow;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Experimental GPU mipmap generation using a fullscreen blit render pass.
 * Must be called on the render thread with the base level already uploaded to {@code texture}.
 */
final class GpuMipmapGenerator {
    private static final Identifier SHADER_ID = Slideshow.id("gpu_mipmap_blit");
    private static final Object COMPILE_LOCK = new Object();
    private static volatile CompiledRenderPipeline sPipeline;
    private static volatile boolean sDisabled;

    private static final String VERTEX_SHADER = """
            #version 330
            #extension GL_ARB_separate_shader_objects : require
            
            layout(location = 0) out vec2 texCoord;
            
            void main() {
                vec2 position = vec2((gl_VertexIndex << 1) & 2, gl_VertexIndex & 2) * 2.0 - 1.0;
                #ifdef RENDERPEARL_DEPTH_IS_ZERO_TO_ONE
                float z = 0.0;
                #else
                float z = -1.0;
                #endif
                gl_Position = vec4(position, z, 1.0);
                texCoord = position * 0.5 + 0.5;
            }
            """;

    private static final String FRAGMENT_SHADER = """
            #version 330
            #extension GL_ARB_separate_shader_objects : require
            
            uniform sampler2D InSampler;
            
            layout(location = 0) in vec2 texCoord;
            
            layout(location = 0) out vec4 fragColor;
            
            void main() {
                fragColor = texture(InSampler, texCoord);
            }
            """;

    private GpuMipmapGenerator() {
    }

    static boolean generate(GpuDevice device, CommandEncoder encoder, GpuTexture texture,
                            int width, int height, int mipLevels, String label) {
        if (mipLevels <= 1 || sDisabled) {
            return !sDisabled;
        }
        CompiledRenderPipeline pipeline = getPipeline(device);
        if (pipeline == null) {
            return false;
        }

        GpuTexture tempTexture = null;
        List<GpuTextureView> views = new ArrayList<>();
        try {
            tempTexture = device.createTexture(label + " mip temp",
                    GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_COPY_SRC | GpuTexture.USAGE_TEXTURE_BINDING,
                    GpuFormat.RGBA8_UNORM, width, height, 1, mipLevels);
            encoder.copyTextureToTexture(texture, tempTexture, 0, 0, 0, 0, 0, width, height);

            GpuSampler sampler = SlideTextures.createSampler(FilterMode.LINEAR, false);
            for (int level = 1; level < mipLevels; level++) {
                final int currentLevel = level;
                final int mipWidth = Math.max(1, width >> level);
                final int mipHeight = Math.max(1, height >> level);

                GpuTextureView sourceView = device.createTextureView(tempTexture, level - 1, 1);
                GpuTextureView destinationView = device.createTextureView(texture, level, 1);
                views.add(sourceView);
                views.add(destinationView);

                try (RenderPass pass = encoder.createRenderPass(
                        () -> "Slideshow mipmap " + label + " level " + currentLevel,
                        RenderPassLayouts.COLOR_ONLY, destinationView,
                        Optional.of(new Vector4f(0.0F, 0.0F, 0.0F, 0.0F)))) {
                    pass.setPipeline(pipeline);
                    pass.setUniform("InSampler", sourceView, sampler);
                    pass.setViewport(0, 0, mipWidth, mipHeight);
                    pass.draw(3, 1, 0, 0);
                }

                if (level + 1 < mipLevels) {
                    // Mirror the newly generated level into the separate source texture for the next pass,
                    // because RenderPearl forbids sampling and attaching the same texture in one render pass.
                    encoder.copyTextureToTexture(texture, tempTexture, level, 0, 0, 0, 0, mipWidth, mipHeight);
                }
            }
            return true;
        } catch (Throwable t) {
            sDisabled = true;
            Slideshow.LOGGER.warn("GPU mipmap generation failed, falling back to CPU mipmaps", t);
            return false;
        } finally {
            for (GpuTextureView view : views) {
                try {
                    view.close();
                } catch (Throwable ignored) {
                }
            }
            if (tempTexture != null) {
                try {
                    tempTexture.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static CompiledRenderPipeline getPipeline(GpuDevice device) {
        CompiledRenderPipeline pipeline = sPipeline;
        if (pipeline != null) {
            return pipeline;
        }
        if (sDisabled) {
            return null;
        }
        synchronized (COMPILE_LOCK) {
            if (sPipeline != null) {
                return sPipeline;
            }
            if (sDisabled) {
                return null;
            }
            try (PipelineBuilder builder = new PipelineBuilder(device)) {
                RenderPipeline definition = RenderPipeline.builder()
                        .withLocation(SHADER_ID)
                        .withVertexShader(SHADER_ID)
                        .withFragmentShader(SHADER_ID)
                        .withBindGroupLayout(BindGroupLayouts.IN_SAMPLER)
                        .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
                        .withCull(false)
                        .withColorTargetState(ColorTargetState.DEFAULT)
                        .build();
                CompiledRenderPipeline.Pending pending = builder.compilePipeline(
                        definition, RenderPassLayouts.COLOR_ONLY.subpass(0), new InlineShaderSource());
                CompiledRenderPipeline compiled = pending.finishCompile();
                if (compiled == null) {
                    sDisabled = true;
                    Slideshow.LOGGER.warn("Failed to compile GPU mipmap generation pipeline, falling back to CPU mipmaps");
                    return null;
                }
                sPipeline = compiled;
                return compiled;
            } catch (Throwable t) {
                sDisabled = true;
                Slideshow.LOGGER.warn("Failed to compile GPU mipmap generation pipeline, falling back to CPU mipmaps", t);
                return null;
            }
        }
    }

    @NullMarked
    private static final class InlineShaderSource implements ShaderSource {
        @Override
        public String getShader(Identifier id, ShaderType type) {
            return type == ShaderType.VERTEX ? VERTEX_SHADER : FRAGMENT_SHADER;
        }

        @Override
        public CachedIncludeSource getInclude(Identifier id) {
            return CachedIncludeSource.createError("not found");
        }

        @Override
        public void close() {
        }
    }
}
