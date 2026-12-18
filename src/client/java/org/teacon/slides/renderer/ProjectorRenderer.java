package org.teacon.slides.renderer;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.teacon.slides.config.Config;
import org.teacon.slides.projector.ProjectorBlock;
import org.teacon.slides.projector.ProjectorBlockEntity;
import org.teacon.slides.slide.Slide;

import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;

import static net.minecraft.world.level.block.state.properties.BlockStateProperties.POWERED;

@NullMarked
public final class ProjectorRenderer implements BlockEntityRenderer<ProjectorBlockEntity, ProjectorRenderState> {
    private final Map<ProjectorBlockEntity, CachedProjector> mCache = new WeakHashMap<>();

    public ProjectorRenderer() {
    }

    @Override
    public ProjectorRenderState createRenderState() {
        return new ProjectorRenderState();
    }

    @Override
    public void extractRenderState(ProjectorBlockEntity blockEntity, ProjectorRenderState state, float partialTick, Vec3 cameraPos, ModelFeatureRenderer.@Nullable CrumblingOverlay crumblingOverlay) {
        BlockEntityRenderer.super.extractRenderState(blockEntity, state, partialTick, cameraPos, crumblingOverlay);

        BlockState blockState = blockEntity.getBlockState();
        ProjectorBlockEntity.ProjectorBlockEntityData data = blockEntity.getProjectorBlockEntityData();
        int color = data.color();
        boolean isPowered = blockState.getValue(POWERED);
        boolean isTransparent = (color & 0xFF000000) == 0;
        if (isPowered || isTransparent) {
            state.active = false;
            state.slide = null;
            return;
        }
        CachedProjector cached = mCache.computeIfAbsent(blockEntity, _ -> new CachedProjector());
        Slide slide = cached.getSlide(data.location());
        if (slide == null) {
            state.active = false;
            state.slide = null;
            return;
        }
        Direction facing = blockState.getValue(BlockStateProperties.FACING);
        ProjectorBlock.InternalRotation rotation = blockState.getValue(ProjectorBlock.ROTATION);
        boolean flipped = rotation.isFlipped();
        boolean doubleSided = data.doubleSided();

        state.active = true;
        state.slide = slide;
        state.width = data.width();
        state.height = data.height();
        state.color = color;
        state.front = flipped || doubleSided;
        state.back = !flipped || doubleSided;
        state.rotation = rotation;
        state.partialTick = partialTick;
        state.updateTransform(cached.getTransform(blockEntity.getBlockPos(), facing, rotation, data));
    }

    @Override
    public void submit(ProjectorRenderState state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
        if (!state.active || state.slide == null) {
            return;
        }
        if (camera.isFrustumCaptured && !camera.cullFrustum.isVisible(state.worldBounds())) {
            return;
        }
        poseStack.pushPose();
        poseStack.mulPose(state.localTransform());
        state.slide.submit(poseStack, collector, state.width, state.height, state.color, state.front, state.back, state.rotation.isFlipped(), SlideState.getAnimationTick(), state.partialTick);
        poseStack.popPose();
    }

    @Override
    public boolean shouldRenderOffScreen() {
        return true;
    }

    @Override
    public int getViewDistance() {
        return Config.getViewDistance();
    }

    private static final class CachedProjector {
        private @Nullable String mSlideLocation;
        private @Nullable SlideState mSlideState;
        private @Nullable ProjectorTransform mTransform;
        private ProjectorBlockEntity.@Nullable ProjectorBlockEntityData mTransformData;
        private @Nullable Direction mFacing;
        private ProjectorBlock.@Nullable InternalRotation mRotation;
        private @Nullable BlockPos mBlockPos;

        @Nullable
        Slide getSlide(String location) {
            if (location.isEmpty()) {
                return null;
            }
            SlideState slideState = mSlideState;
            if (slideState == null || !location.equals(mSlideLocation) || slideState.isRetired()) {
                slideState = SlideState.getState(location);
                mSlideLocation = location;
                mSlideState = slideState;
            }
            return slideState.getWithUpdate();
        }

        ProjectorTransform getTransform(BlockPos blockPos, Direction facing, ProjectorBlock.InternalRotation rotation,
                                        ProjectorBlockEntity.ProjectorBlockEntityData data) {
            ProjectorTransform transform = mTransform;
            if (transform == null || mTransformData != data || mFacing != facing || mRotation != rotation
                    || !Objects.equals(blockPos, mBlockPos)) {
                transform = ProjectorTransform.create(blockPos, facing, rotation,
                        data.width(), data.height(), data.offsetX(), data.offsetY(), data.offsetZ());
                mTransform = transform;
                mTransformData = data;
                mFacing = facing;
                mRotation = rotation;
                mBlockPos = blockPos;
            }
            return transform;
        }
    }
}
