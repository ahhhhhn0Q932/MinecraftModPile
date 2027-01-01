package dev.geow.client;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;

/**
 * ModMenu 入口：软依赖（用户没装 ModMenu 或 Cloth Config 时绝不加载配置界面类导致崩溃）。
 */
public class GeowModMenuIntegration implements ModMenuApi {

    @Override
    public ConfigScreenFactory<?> getModConfigScreenFactory() {
        // 只有 ModMenu 与 Cloth Config 都存在时才打开设置页；本类仅在 ModMenu 加载时由 ModMenu 反射调用
        if (FabricLoader.getInstance().isModLoaded("cloth-config")) {
            return parent -> dev.geow.client.ClothConfigBridge.create(parent);
        }
        return parent -> new SimpleInfoScreen(parent);
    }

    /** 缺少 Cloth Config 时的简洁不透明说明页（整页浮层）。 */
    public static class SimpleInfoScreen extends Screen {
        private final Screen parent;
        protected SimpleInfoScreen(Screen parent) {
            super(Text.literal("Geographic World"));
            this.parent = parent;
        }
        @Override
        public void render(net.minecraft.client.gui.DrawContext ctx, int mouseX, int mouseY, float delta) {
            super.render(ctx, mouseX, mouseY, delta);
            ctx.drawCenteredTextWithShadow(textRenderer, Text.literal("Geographic World v0.0.1"), width / 2, height / 2 - 20, 0xFFFFFF);
            ctx.drawCenteredTextWithShadow(textRenderer, Text.literal("安装 Cloth Config 后可在此修改设置（当前 Step 0 以纯计算模型为主）"), width / 2, height / 2, 0xCCCCCC);
        }
        @Override
        public void close() {
            if (client != null) client.setScreen(parent);
        }
    }
}
