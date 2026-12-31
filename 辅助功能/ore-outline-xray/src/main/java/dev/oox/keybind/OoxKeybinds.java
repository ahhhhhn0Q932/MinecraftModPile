package dev.oox.keybind;

import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import org.lwjgl.glfw.GLFW;

/** 按键绑定：默认 V 键切换矿石透视。 */
public final class OoxKeybinds {

    private OoxKeybinds() {}

    public static KeyBinding toggle;

    public static void register() {
        toggle = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.ore_outline_xray.toggle",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_V,
                "category.ore_outline_xray"));
    }
}
