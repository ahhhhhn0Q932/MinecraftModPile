package dev.oox.compat;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;
import net.fabricmc.loader.api.FabricLoader;

/**
 * ModMenu 入口点：在 ModMenu 里给本模组挂「设置」按钮。
 *
 * - 装了 Cloth Config：打开完整的可视化设置界面（见 OoxClothScreen）。
 * - 没装 Cloth Config：打开一个提示屏，指引安装或继续用 /oox 命令。
 */
public class OoxModMenu implements ModMenuApi {

    @Override
    public ConfigScreenFactory<?> getModConfigScreenFactory() {
        if (FabricLoader.getInstance().isModLoaded("cloth-config2")) {
            return OoxClothScreen::build;
        }
        return OoxFallbackScreen::new;
    }
}
