package org.teacon.slides;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;
import org.jspecify.annotations.NullMarked;
import org.teacon.slides.screen.ConfigScreen;

@NullMarked
public final class SlideshowMenu implements ModMenuApi {
    @Override
    public ConfigScreenFactory<?> getModConfigScreenFactory() {
        return ConfigScreen::new;
    }
}
