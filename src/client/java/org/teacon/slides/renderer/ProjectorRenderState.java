package org.teacon.slides.renderer;

import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix4f;
import org.jspecify.annotations.Nullable;
import org.teacon.slides.projector.ProjectorBlock;
import org.teacon.slides.slide.Slide;

import java.util.Objects;

public final class ProjectorRenderState extends BlockEntityRenderState {
    public boolean active;
    public Slide slide;
    public float width;
    public float height;
    public int color;
    public boolean front;
    public boolean back;
    public ProjectorBlock.InternalRotation rotation = ProjectorBlock.InternalRotation.NONE;
    public float partialTick;
    private @Nullable ProjectorTransform mTransform;

    void updateTransform(ProjectorTransform transform) {
        mTransform = transform;
    }

    Matrix4f localTransform() {
        return Objects.requireNonNull(mTransform).localTransform();
    }

    AABB worldBounds() {
        return Objects.requireNonNull(mTransform).worldBounds();
    }
}
