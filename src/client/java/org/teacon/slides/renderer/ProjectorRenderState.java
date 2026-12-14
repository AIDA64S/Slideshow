package org.teacon.slides.renderer;

import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.core.Direction;
import org.teacon.slides.projector.ProjectorBlock;
import org.teacon.slides.slide.Slide;

public final class ProjectorRenderState extends BlockEntityRenderState {
    public boolean active;
    public Slide slide;
    public float width;
    public float height;
    public int color;
    public boolean front;
    public boolean back;
    public Direction facing = Direction.NORTH;
    public ProjectorBlock.InternalRotation rotation = ProjectorBlock.InternalRotation.NONE;
    public float offsetX;
    public float offsetY;
    public float offsetZ;
    public float partialTick;
}
