package org.teacon.slides;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.core.registries.BuiltInClientRegistries;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.core.Registry;
import org.teacon.slides.cache.ImageCache;
import org.teacon.slides.config.Config;
import org.teacon.slides.projector.ProjectorBlockEntity;
import org.teacon.slides.projector.ProjectorContainerMenu;
import org.teacon.slides.renderer.ProjectorRenderState;
import org.teacon.slides.renderer.ProjectorRenderer;
import org.teacon.slides.renderer.SlideState;
import org.teacon.slides.screen.ProjectorScreen;
import org.teacon.slides.texture.SlideDecodeService;
import org.teacon.slides.texture.SlideRenderTypes;

public final class SlideshowClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        BlockEntityRendererProvider<ProjectorBlockEntity, ProjectorRenderState> rendererProvider = _ -> new ProjectorRenderer();
        Registry.register(BuiltInClientRegistries.BLOCK_ENTITY_RENDERER, Slideshow.id("projector"), rendererProvider);

        MenuScreens.ScreenConstructor<ProjectorContainerMenu, ProjectorScreen> screenConstructor = ProjectorScreen::new;
        Registry.register(BuiltInClientRegistries.MENU_SCREEN, Slideshow.id("projector"), screenConstructor);

        ClientTickEvents.START_CLIENT_TICK.register(SlideState::tick);

        LevelRenderEvents.AFTER_RENDER_PASS.register(_ -> SlideDecodeService.processUploads());

        ClientPlayConnectionEvents.DISCONNECT.register((_, _) -> SlideState.onPlayerLeft());
        ClientLifecycleEvents.CLIENT_STOPPING.register(_ -> ImageCache.shutdown());

        SlideRenderTypes.init();
        Config.refreshProperties();
    }
}
