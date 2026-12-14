package org.teacon.slides.renderer;

import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix4f;
import org.joml.Vector3f;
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

    private final Matrix4f mLocalTransform = new Matrix4f();
    private AABB mWorldBounds = new AABB(0.0, 0.0, 0.0, 0.0, 0.0, 0.0);
    private boolean mTransformCached;
    private BlockPos mCachedBlockPos;
    private Direction mCachedFacing;
    private ProjectorBlock.InternalRotation mCachedRotation;
    private float mCachedWidth;
    private float mCachedHeight;
    private float mCachedOffsetX;
    private float mCachedOffsetY;
    private float mCachedOffsetZ;

    void updateTransformCache(BlockPos blockPos) {
        BlockPos pos = blockPos == null ? BlockPos.ZERO : blockPos;
        if (mTransformCached && pos.equals(mCachedBlockPos)
                && facing == mCachedFacing && rotation == mCachedRotation
                && width == mCachedWidth && height == mCachedHeight
                && offsetX == mCachedOffsetX && offsetY == mCachedOffsetY && offsetZ == mCachedOffsetZ) {
            return;
        }
        mCachedBlockPos = pos;
        mCachedFacing = facing;
        mCachedRotation = rotation;
        mCachedWidth = width;
        mCachedHeight = height;
        mCachedOffsetX = offsetX;
        mCachedOffsetY = offsetY;
        mCachedOffsetZ = offsetZ;

        mLocalTransform.identity()
                .translate(0.5f, 0.5f, 0.5f)
                .rotate(facing.getRotation())
                .translate(0.0f, 0.5f, 0.0f)
                .mul(rotation.matrix())
                .translate(-0.5f, 0.0f, 0.5f - height)
                .translate(offsetX, -offsetZ, offsetY)
                .scale(width, 1.0f, height);

        float minX = Float.POSITIVE_INFINITY;
        float minY = Float.POSITIVE_INFINITY;
        float minZ = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY;
        float maxY = Float.NEGATIVE_INFINITY;
        float maxZ = Float.NEGATIVE_INFINITY;
        Vector3f corner = new Vector3f();
        for (int x = 0; x <= 1; x++) {
            for (int z = 0; z <= 1; z++) {
                mLocalTransform.transformPosition(x, 0.0f, z, corner);
                double worldX = pos.getX() + corner.x;
                double worldY = pos.getY() + corner.y;
                double worldZ = pos.getZ() + corner.z;
                if (worldX < minX) minX = (float) worldX;
                if (worldY < minY) minY = (float) worldY;
                if (worldZ < minZ) minZ = (float) worldZ;
                if (worldX > maxX) maxX = (float) worldX;
                if (worldY > maxY) maxY = (float) worldY;
                if (worldZ > maxZ) maxZ = (float) worldZ;
            }
        }
        mWorldBounds = new AABB(minX - 0.01, minY - 0.01, minZ - 0.01,
                maxX + 0.01, maxY + 0.01, maxZ + 0.01);
        mTransformCached = true;
    }

    Matrix4f localTransform() {
        return mLocalTransform;
    }

    AABB worldBounds() {
        return mWorldBounds;
    }
}
