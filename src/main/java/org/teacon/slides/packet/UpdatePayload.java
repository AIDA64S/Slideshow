package org.teacon.slides.packet;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.teacon.slides.Slideshow;
import org.teacon.slides.projector.ProjectorBlock;
import org.teacon.slides.projector.ProjectorBlockEntity;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

public class UpdatePayload implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<UpdatePayload> UPDATE_CHANNEL = new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath(Slideshow.ID, "update"));

    public static final StreamCodec<FriendlyByteBuf, UpdatePayload> UPDATE = StreamCodec.of((buf, data) -> data.writeToBuf(buf), UpdatePayload::new);

    private final BlockPos blockPos;
    private final @Nullable ProjectorBlockEntity.ProjectorBlockEntityData data;
    private final @Nullable ProjectorBlock.InternalRotation rotation;

    public UpdatePayload(BlockPos blockPos, @Nullable ProjectorBlockEntity.ProjectorBlockEntityData data,
                         @Nullable ProjectorBlock.InternalRotation rotation) {
        this.blockPos = blockPos;
        this.data = data;
        this.rotation = rotation;
    }

    public UpdatePayload(FriendlyByteBuf buf) {
        this.blockPos = buf.readBlockPos();
        String location = buf.readUtf();
        int color = buf.readInt();
        float width = buf.readFloat();
        float height = buf.readFloat();
        float offsetX = buf.readFloat();
        float offsetY = buf.readFloat();
        float offsetZ = buf.readFloat();
        boolean doubleSided = buf.readBoolean();
        boolean keepAspectRatio = buf.readBoolean();
        String rotationName = buf.readUtf();
        ProjectorBlockEntity.ProjectorBlockEntityData parsedData;
        ProjectorBlock.InternalRotation parsedRotation;
        try {
            parsedData = new ProjectorBlockEntity.ProjectorBlockEntityData(location, color, width, height,
                    offsetX, offsetY, offsetZ, doubleSided, keepAspectRatio);
            parsedRotation = Enum.valueOf(ProjectorBlock.InternalRotation.class, rotationName);
        } catch (IllegalArgumentException ignored) {
            parsedData = null;
            parsedRotation = null;
        }
        this.data = parsedData;
        this.rotation = parsedRotation;
    }

    public void writeToBuf(FriendlyByteBuf buf) {
        ProjectorBlockEntity.ProjectorBlockEntityData data = this.data;
        ProjectorBlock.InternalRotation rotation = this.rotation;
        if (data == null || rotation == null) {
            throw new IllegalStateException("Cannot encode invalid projector update");
        }
        buf.writeBlockPos(this.blockPos);
        buf.writeUtf(data.location());
        buf.writeInt(data.color());
        buf.writeFloat(data.width());
        buf.writeFloat(data.height());
        buf.writeFloat(data.offsetX());
        buf.writeFloat(data.offsetY());
        buf.writeFloat(data.offsetZ());
        buf.writeBoolean(data.doubleSided());
        buf.writeBoolean(data.keepAspectRatio());
        buf.writeUtf(rotation.name());
    }

    @SuppressWarnings("resource")
    public void handle(ServerPlayer player) {
        ProjectorBlockEntity.ProjectorBlockEntityData data = this.data;
        ProjectorBlock.InternalRotation rotation = this.rotation;
        if (data == null || rotation == null) {
            Slideshow.LOGGER.debug("Ignoring invalid projector update from {}", player.getName().getString());
            return;
        }
        if (!player.isWithinBlockInteractionRange(this.blockPos, 1.0)) {
            return;
        }
        if (player.level().isLoaded(this.blockPos)) {
            BlockEntity blockEntity = player.level().getBlockEntity(this.blockPos);
            if (blockEntity instanceof ProjectorBlockEntity projectorBlockEntity) {
                projectorBlockEntity.setServerData(data, rotation);
            }
        }
    }

    @Nonnull
    @Override
    public Type<? extends CustomPacketPayload> type() {
        return UPDATE_CHANNEL;
    }
}
