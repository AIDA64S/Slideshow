package org.teacon.slides.renderer;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.teacon.slides.config.Config;
import org.teacon.slides.projector.ProjectorBlock;
import org.teacon.slides.projector.ProjectorBlockEntity;
import org.teacon.slides.slide.Slide;

import javax.annotation.Nonnull;

import static net.minecraft.world.level.block.state.properties.BlockStateProperties.POWERED;

public final class ProjectorRenderer implements BlockEntityRenderer<ProjectorBlockEntity, ProjectorRenderState> {

    public ProjectorRenderer() {
    }

    @Override
    public ProjectorRenderState createRenderState() {
        return new ProjectorRenderState();
    }

    @Override
    public void extractRenderState(ProjectorBlockEntity blockEntity, ProjectorRenderState state, float partialTick,
                                   Vec3 cameraPos, ModelFeatureRenderer.CrumblingOverlay crumblingOverlay) {
        BlockEntityRenderer.super.extractRenderState(blockEntity, state, partialTick, cameraPos, crumblingOverlay);

        BlockState blockState = blockEntity.getBlockState();
        ProjectorBlockEntity.ProjectorBlockEntityData data = blockEntity.getProjectorBlockEntityData();
        int color = data.getColor();
        boolean isPowered = blockState.getValue(POWERED);
        boolean isTransparent = (color & 0xFF000000) == 0;
        Slide slide = isPowered || isTransparent ? null : SlideState.getSlide(data.getLocation());

        if (slide == null) {
            state.active = false;
            state.slide = null;
            return;
        }

        ProjectorBlock.InternalRotation rotation = blockState.getValue(ProjectorBlock.ROTATION);
        boolean flipped = rotation.isFlipped();
        boolean doubleSided = data.isDoubleSided();

        state.active = true;
        state.slide = slide;
        state.width = data.getWidth();
        state.height = data.getHeight();
        state.color = color;
        state.front = flipped || doubleSided;
        state.back = !flipped || doubleSided;
        state.facing = blockState.getValue(BlockStateProperties.FACING);
        state.rotation = rotation;
        state.offsetX = data.getOffsetX();
        state.offsetY = data.getOffsetY();
        state.offsetZ = data.getOffsetZ();
        state.partialTick = partialTick;
    }

    @Override
    public void submit(ProjectorRenderState state, PoseStack poseStack, SubmitNodeCollector collector,
                       CameraRenderState camera) {
        if (!state.active || state.slide == null) {
            return;
        }

        poseStack.pushPose();
        transformToSlideSpace(poseStack, state);
        state.slide.submit(poseStack, collector, state.width, state.height, state.color,
                state.front, state.back, SlideState.getAnimationTick(), state.partialTick);
        poseStack.popPose();
    }

    private static void transformToSlideSpace(PoseStack poseStack, ProjectorRenderState state) {
        poseStack.translate(0.5f, 0.5f, 0.5f);
        poseStack.rotate(state.facing.getRotation());
        poseStack.translate(0.0f, 0.5f, 0.0f);
        poseStack.mulPose(state.rotation.matrix());
        poseStack.translate(-0.5f, 0.0f, 0.5f - state.height);
        poseStack.translate(state.offsetX, -state.offsetZ, state.offsetY);
        poseStack.scale(state.width, 1.0f, state.height);
    }

    @Override
    public boolean shouldRenderOffScreen() {
        return true;
    }

    @Override
    public int getViewDistance() {
        return Config.getViewDistance();
    }
}
