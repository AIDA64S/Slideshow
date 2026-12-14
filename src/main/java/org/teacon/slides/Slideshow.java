package org.teacon.slides;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.fabricmc.fabric.api.menu.v1.ExtendedMenuType;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.teacon.slides.packet.OpenMenuPayload;
import org.teacon.slides.packet.UpdatePayload;
import org.teacon.slides.projector.ProjectorBlock;
import org.teacon.slides.projector.ProjectorBlockEntity;
import org.teacon.slides.projector.ProjectorContainerMenu;

public final class Slideshow implements ModInitializer {
    public static final String ID = "slide_show";
    public static final Logger LOGGER = LoggerFactory.getLogger("SlideShow");

    public static final ResourceKey<Block> PROJECTOR_BLOCK_KEY = ResourceKey.create(Registries.BLOCK, Identifier.fromNamespaceAndPath(ID, "projector"));
    public static final ResourceKey<Item> PROJECTOR_ITEM_KEY = ResourceKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath(ID, "projector"));
    public static final ProjectorBlock PROJECTOR = new ProjectorBlock(PROJECTOR_BLOCK_KEY);
    public static final BlockEntityType<ProjectorBlockEntity> PROJECTOR_BLOCK_ENTITY = ProjectorBlockEntity.create();
    public static final BlockItem PROJECTOR_BLOCK_ITEM = new BlockItem(PROJECTOR,
            new Item.Properties().setId(PROJECTOR_ITEM_KEY).useBlockDescriptionPrefix());

    public static final ExtendedMenuType<ProjectorContainerMenu, OpenMenuPayload> PROJECTOR_MENU =
            new ExtendedMenuType<>((syncId, inventory, data) -> new ProjectorContainerMenu(syncId, data), OpenMenuPayload.OPEN_MENU);

    public static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(ID, path);
    }

    @Override
    public void onInitialize() {
        Identifier projectorId = id("projector");
        Registry.register(BuiltInRegistries.BLOCK, PROJECTOR_BLOCK_KEY, PROJECTOR);
        Registry.register(BuiltInRegistries.ITEM, PROJECTOR_ITEM_KEY, PROJECTOR_BLOCK_ITEM);
        Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE, projectorId, PROJECTOR_BLOCK_ENTITY);
        Registry.register(BuiltInRegistries.MENU, projectorId, PROJECTOR_MENU);

        ResourceKey<CreativeModeTab> toolsAndUtilities = ResourceKey.create(Registries.CREATIVE_MODE_TAB,
                Identifier.withDefaultNamespace("tools_and_utilities"));
        CreativeModeTabEvents.modifyOutputEvent(toolsAndUtilities).register(output -> output.accept(PROJECTOR_BLOCK_ITEM));

        PayloadTypeRegistry.serverboundPlay().register(UpdatePayload.UPDATE_CHANNEL, UpdatePayload.UPDATE);

        ServerPlayNetworking.registerGlobalReceiver(UpdatePayload.UPDATE_CHANNEL, (payload, context) ->
                payload.handle(context.player()));

        LOGGER.info("Slideshow initialized");
    }
}
