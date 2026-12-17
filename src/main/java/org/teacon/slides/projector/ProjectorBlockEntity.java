package org.teacon.slides.projector;

import net.fabricmc.fabric.api.menu.v1.ExtendedMenuProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderGetter;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.teacon.slides.Slideshow;
import org.teacon.slides.packet.OpenMenuPayload;

import java.net.URI;
import java.util.Set;

@NullMarked
public final class ProjectorBlockEntity extends BlockEntity implements ExtendedMenuProvider<OpenMenuPayload> {
    private ProjectorBlockEntityData projectorBlockEntityData = ProjectorBlockEntityData.DEFAULT;

    private ProjectorBlockEntity(BlockPos blockPos, BlockState blockState) {
        super(Slideshow.PROJECTOR_BLOCK_ENTITY, blockPos, blockState);
    }

    public static BlockEntityType<ProjectorBlockEntity> create() {
        return new BlockEntityType<>(ProjectorBlockEntity::new, Set.of(Slideshow.PROJECTOR));
    }

    public void setClientData(ProjectorBlockEntityData projectorBlockEntityData) {
        this.projectorBlockEntityData = projectorBlockEntityData;
    }

    public void setServerData(ProjectorBlockEntityData projectorBlockEntityData, ProjectorBlock.InternalRotation rotation) {
        if (level != null && !level.isClientSide()) {
            this.projectorBlockEntityData = projectorBlockEntityData;
            this.setChanged();
            BlockState oldState = this.getBlockState();
            BlockState newState = oldState.setValue(ProjectorBlock.ROTATION, rotation);
            if (newState != oldState) {
                this.level.setBlockAndUpdate(this.getBlockPos(), newState);
            } else {
                this.level.sendBlockUpdated(this.getBlockPos(), oldState, newState, ProjectorBlock.UPDATE_CLIENTS);
            }
        }
    }

    public ProjectorBlockEntityData getProjectorBlockEntityData() {
        return this.projectorBlockEntityData;
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        ProjectorBlockEntityData data = this.projectorBlockEntityData;
        output.putString("ImageLocation", data.location());
        output.putInt("Color", data.color());
        output.putFloat("Width", data.width());
        output.putFloat("Height", data.height());
        output.putFloat("OffsetX", data.offsetX());
        output.putFloat("OffsetY", data.offsetY());
        output.putFloat("OffsetZ", data.offsetZ());
        output.putBoolean("DoubleSided", data.doubleSided());
        output.putBoolean("KeepAspectRatio", data.keepAspectRatio());
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        String location = input.getStringOr("ImageLocation", "");
        if (!ProjectorBlockEntityData.isValidLocation(location)) {
            location = "";
        }
        float width = input.getFloatOr("Width", 1.0F);
        if (!ProjectorBlockEntityData.isValidDimension(width)) {
            width = 1.0F;
        }
        float height = input.getFloatOr("Height", 1.0F);
        if (!ProjectorBlockEntityData.isValidDimension(height)) {
            height = 1.0F;
        }
        float offsetX = input.getFloatOr("OffsetX", 0.0F);
        if (!ProjectorBlockEntityData.isValidOffset(offsetX)) {
            offsetX = 0.0F;
        }
        float offsetY = input.getFloatOr("OffsetY", 0.0F);
        if (!ProjectorBlockEntityData.isValidOffset(offsetY)) {
            offsetY = 0.0F;
        }
        float offsetZ = input.getFloatOr("OffsetZ", 0.0F);
        if (!ProjectorBlockEntityData.isValidOffset(offsetZ)) {
            offsetZ = 0.0F;
        }
        int color = input.getIntOr("Color", 0xFFFFFFFF);
        boolean doubleSided = input.getBooleanOr("DoubleSided", true);
        boolean keepAspectRatio = input.getBooleanOr("KeepAspectRatio", true);
        this.projectorBlockEntityData = new ProjectorBlockEntityData(location, color, width, height,
                offsetX, offsetY, offsetZ, doubleSided, keepAspectRatio);
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    public CompoundTag getUpdateTag(HolderGetter.Provider provider) {
        return this.saveWithFullMetadata(provider);
    }

    @Override
    public Component getDisplayName() {
        return Component.translatable("block.slide_show.projector");
    }

    @Override
    public AbstractContainerMenu createMenu(int i, Inventory inventory, Player player) {
        return Slideshow.PROJECTOR_MENU.create(i, inventory, new OpenMenuPayload(this.getBlockPos()));
    }

    @Override
    public OpenMenuPayload getScreenOpeningData(ServerPlayer player) {
        return new OpenMenuPayload(this.getBlockPos());
    }

    public record ProjectorBlockEntityData(String location, int color, float width, float height, float offsetX,
                                           float offsetY, float offsetZ, boolean doubleSided, boolean keepAspectRatio) {
        public static final int MAX_LOCATION_LENGTH = 512;
        public static final float MAX_DIMENSION = 1000000.0F;
        public static final float MAX_OFFSET = 1000000.0F;
        public static final ProjectorBlockEntityData DEFAULT = new ProjectorBlockEntityData("", 0xFFFFFFFF, 1.0F, 1.0F, 0.0F, 0.0F, 0.0F, true, true);

        public ProjectorBlockEntityData {
            if (!isValidLocation(location)) {
                throw new IllegalArgumentException("Invalid projector image location");
            }
            if (!isValidDimension(width)) {
                throw new IllegalArgumentException("Invalid projector width: " + width);
            }
            if (!isValidDimension(height)) {
                throw new IllegalArgumentException("Invalid projector height: " + height);
            }
            if (!isValidOffset(offsetX)) {
                throw new IllegalArgumentException("Invalid projector X offset: " + offsetX);
            }
            if (!isValidOffset(offsetY)) {
                throw new IllegalArgumentException("Invalid projector Y offset: " + offsetY);
            }
            if (!isValidOffset(offsetZ)) {
                throw new IllegalArgumentException("Invalid projector Z offset: " + offsetZ);
            }
        }

        public static boolean isValidLocation(@Nullable String location) {
            if (location == null || location.length() > MAX_LOCATION_LENGTH) {
                return false;
            }
            if (location.isEmpty()) {
                return true;
            }
            try {
                URI uri = URI.create(location);
                if (!uri.isAbsolute() || uri.getRawAuthority() == null || uri.getRawAuthority().isEmpty()) {
                    return false;
                }
                String scheme = uri.getScheme();
                return "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme);
            } catch (IllegalArgumentException e) {
                return false;
            }
        }

        public static boolean isValidDimension(float value) {
            return Float.isFinite(value) && value != 0.0F && Math.abs(value) <= MAX_DIMENSION;
        }

        public static boolean isValidOffset(float value) {
            return Float.isFinite(value) && Math.abs(value) <= MAX_OFFSET;
        }
    }
}
