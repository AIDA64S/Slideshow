package org.teacon.slides.projector;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import org.teacon.slides.Slideshow;
import org.teacon.slides.packet.OpenMenuPayload;

import javax.annotation.Nonnull;

public final class ProjectorContainerMenu extends AbstractContainerMenu {
    private final BlockPos blockPos;

    public ProjectorContainerMenu(int i, OpenMenuPayload openMenuPayload) {
        super(Slideshow.PROJECTOR_MENU, i);
        this.blockPos = openMenuPayload.blockPos();
    }

    @Override
    @Nonnull
    public ItemStack quickMoveStack(@Nonnull Player player, int i) {
        return ItemStack.EMPTY;
    }

    @Override
    @SuppressWarnings("resource")
    public boolean stillValid(@Nonnull Player player) {
        if (!player.level().isLoaded(this.blockPos)) {
            return false;
        }
        if (!player.isWithinBlockInteractionRange(this.blockPos, 1.0)) {
            return false;
        }
        return player.level().getBlockEntity(this.blockPos) instanceof ProjectorBlockEntity;
    }

    public BlockPos getBlockPos() {
        return blockPos;
    }
}
