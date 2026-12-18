package org.teacon.slides.renderer;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.teacon.slides.projector.ProjectorBlock;

final class ProjectorTransform {
    private final Matrix4f mLocalTransform;
    private final AABB mWorldBounds;

    private ProjectorTransform(Matrix4f localTransform, AABB worldBounds) {
        mLocalTransform = localTransform;
        mWorldBounds = worldBounds;
    }

    static ProjectorTransform create(BlockPos pos, Direction facing, ProjectorBlock.InternalRotation rotation,
                                     float width, float height, float offsetX, float offsetY, float offsetZ) {
        Matrix4f localTransform = new Matrix4f();
        localTransform.identity()
                .translate(0.5f, 0.5f, 0.5f)
                .rotate(facing.getRotation())
                .translate(0.0f, 0.5f, 0.0f)
                .mul(rotation.matrix())
                .translate(-0.5f, 0.0f, 0.5f - height)
                .translate(offsetX, -offsetZ, -offsetY)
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
                localTransform.transformPosition(x, 0.0f, z, corner);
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
        AABB worldBounds = new AABB(minX - 0.01, minY - 0.01, minZ - 0.01,
                maxX + 0.01, maxY + 0.01, maxZ + 0.01);
        return new ProjectorTransform(localTransform, worldBounds);
    }

    Matrix4f localTransform() {
        return mLocalTransform;
    }

    AABB worldBounds() {
        return mWorldBounds;
    }
}
