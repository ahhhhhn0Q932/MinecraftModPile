package dev.oox.keybind;

import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import org.lwjgl.glfw.GLFW;

/** 按键绑定：V 一键开关、R 渲染样式轮换、G 扫描模式轮换、B 边框/面切换。均可在游戏设置中改键。 */
public final class OoxKeybinds {

    private OoxKeybinds() {}

    public static KeyBinding toggle;
    public static KeyBinding cycleRender;
    public static KeyBinding cycleSearch;
    public static KeyBinding cycleBorderFace;

    public static void register() {
        String cat = "category.ore_outline_xray";
        toggle = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.ore_outline_xray.toggle",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_V,
                cat));
        cycleRender = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.ore_outline_xray.cycle_render",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_R,
                cat));
        cycleSearch = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.ore_outline_xray.cycle_search",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_G,
                cat));
        cycleBorderFace = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.ore_outline_xray.cycle_border_face",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_B,
                cat));
    }
}
