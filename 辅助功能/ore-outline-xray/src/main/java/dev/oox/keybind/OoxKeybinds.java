package dev.oox.keybind;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import org.lwjgl.glfw.GLFW;

/**
 * 组合快捷键管理器（不占用原版 KeyBinding 槽位，所以不会跟别人的模组或原版单键打架）：
 * 直接在每 tick 通过 GLFW 检查「修饰键是否按住 + 主键是否刚按下」的边沿事件，并带 400ms 防抖。
 *
 * 默认组合（避开占满的 V/R/G/B 单键）：
 *  - Alt + V     ：开启/关闭透视
 *  - Alt + R     ：轮换渲染样式
 *  - Alt + G     ：轮换搜索模式
 *  - Alt + B     ：边框/面切换
 *
 * 用户也可在 ModMenu「按键与快捷键」里把修饰键改为 无（恢复单键 V 等）或 Ctrl/Shift。
 */
public final class OoxKeybinds {

    private OoxKeybinds() {}

    // 保留原版 KeyBinding 引用以兼容已有 option 配置（默认设为未绑定 -1 避免抢键，由组合引擎接管）
    public static KeyBinding toggle;
    public static KeyBinding cycleRender;
    public static KeyBinding cycleSearch;
    public static KeyBinding cycleBorderFace;

    private static final Gson GSON = new GsonBuilder().create();
    private static final Path CFG_PATH = Path.of("config", "ore_outline_xray_keybinds.json");

    public static final class Combo {
        public String name;
        public int modifierMask = 0; // 1=ALT, 2=CTRL, 4=SHIFT, 8=SUPER（可位或组合成双修饰键）
        public int keyCode;          // GLFW keycode，-1 = 禁用该快捷键
        public transient boolean lastDown;

        public Combo(String name, int mod, int key) {
            this.name = name; this.modifierMask = mod; this.keyCode = key;
        }
    }

    public static Combo toggleCombo = new Combo("开关透视", 1, GLFW.GLFW_KEY_V);        // Alt+V
    public static Combo renderCombo = new Combo("轮换渲染样式", 1, GLFW.GLFW_KEY_R);     // Alt+R
    public static Combo searchCombo = new Combo("轮换搜索模式", 1, GLFW.GLFW_KEY_G);     // Alt+G
    public static Combo borderFaceCombo = new Combo("切换边框/面", 1, GLFW.GLFW_KEY_B);  // Alt+B

    public static void register() {
        String cat = "category.ore_outline_xray";
        // 注册到按键列表方便用户在原版界面看到名称（主控由组合引擎完成，默认主绑定键设为未分配以免单键误触）
        toggle = KeyBindingHelper.registerKeyBinding(new KeyBinding("key.ore_outline_xray.toggle", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_UNKNOWN, cat));
        cycleRender = KeyBindingHelper.registerKeyBinding(new KeyBinding("key.ore_outline_xray.cycle_render", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_UNKNOWN, cat));
        cycleSearch = KeyBindingHelper.registerKeyBinding(new KeyBinding("key.ore_outline_xray.cycle_search", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_UNKNOWN, cat));
        cycleBorderFace = KeyBindingHelper.registerKeyBinding(new KeyBinding("key.ore_outline_xray.cycle_border_face", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_UNKNOWN, cat));
        load();
    }

    /** 返回本 tick 刚触发（上升沿且防抖通过）的快捷键编号：0 无，1 开关，2 渲染，3 搜索，4 边框面。 */
    public static int pollTriggered() {
        long now = System.currentTimeMillis();
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.currentScreen != null) return 0; // 打开菜单时不触发快捷键，避免打字误触

        long h = mc.getWindow().getHandle();
        boolean alt = keyDown(h, GLFW.GLFW_KEY_LEFT_ALT) || keyDown(h, GLFW.GLFW_KEY_RIGHT_ALT);
        boolean ctrl = keyDown(h, GLFW.GLFW_KEY_LEFT_CONTROL) || keyDown(h, GLFW.GLFW_KEY_RIGHT_CONTROL);
        boolean shift = keyDown(h, GLFW.GLFW_KEY_LEFT_SHIFT) || keyDown(h, GLFW.GLFW_KEY_RIGHT_SHIFT);
        boolean sup = keyDown(h, GLFW.GLFW_KEY_LEFT_SUPER) || keyDown(h, GLFW.GLFW_KEY_RIGHT_SUPER);

        if (checkEdge(toggleCombo, h, alt, ctrl, shift, sup) && now - lastFired[0] > 400) { lastFired[0] = now; return 1; }
        if (checkEdge(renderCombo, h, alt, ctrl, shift, sup) && now - lastFired[1] > 400) { lastFired[1] = now; return 2; }
        if (checkEdge(searchCombo, h, alt, ctrl, shift, sup) && now - lastFired[2] > 400) { lastFired[2] = now; return 3; }
        if (checkEdge(borderFaceCombo, h, alt, ctrl, shift, sup) && now - lastFired[3] > 400) { lastFired[3] = now; return 4; }
        return 0;
    }

    private static final long[] lastFired = new long[4];

    private static boolean keyDown(long handle, int glfwKey) {
        return InputUtil.isKeyPressed(handle, glfwKey);
    }

    private static boolean checkEdge(Combo c, long h, boolean alt, boolean ctrl, boolean shift, boolean sup) {
        if (c == null || c.keyCode < 0) return false;
        // 修饰键必须精确匹配（按了 Alt+V 就不会触发 Ctrl+Alt+V 或裸 V）
        boolean modMatch = (alt == ((c.modifierMask & 1) != 0))
                && (ctrl == ((c.modifierMask & 2) != 0))
                && (shift == ((c.modifierMask & 4) != 0))
                && (sup == ((c.modifierMask & 8) != 0));
        boolean down = modMatch && keyDown(h, c.keyCode);
        boolean fire = down && !c.lastDown;
        c.lastDown = down;
        return fire;
    }

    public static String describe(Combo c) {
        if (c == null || c.keyCode < 0) return "未绑定";
        StringBuilder sb = new StringBuilder();
        if ((c.modifierMask & 1) != 0) sb.append("Alt+");
        if ((c.modifierMask & 2) != 0) sb.append("Ctrl+");
        if ((c.modifierMask & 4) != 0) sb.append("Shift+");
        if ((c.modifierMask & 8) != 0) sb.append("Win+");
        String keyName = GLFW.glfwGetKeyName(c.keyCode, 0);
        if (keyName != null && !keyName.isEmpty()) {
            sb.append(keyName.toUpperCase());
        } else {
            String tr = GLFW.glfwGetKeyName(c.keyCode, 0);
            sb.append(keyNameFromCode(c.keyCode));
        }
        return sb.toString();
    }

    private static String keyNameFromCode(int code) {
        if (code >= GLFW.GLFW_KEY_F1 && code <= GLFW.GLFW_KEY_F25) return "F" + (code - GLFW.GLFW_KEY_F1 + 1);
        return switch (code) {
            case GLFW.GLFW_KEY_SPACE -> "空格";
            case GLFW.GLFW_KEY_TAB -> "Tab";
            case GLFW.GLFW_KEY_ENTER -> "回车";
            case GLFW.GLFW_KEY_UP -> "上方向键";
            case GLFW.GLFW_KEY_DOWN -> "下方向键";
            case GLFW.GLFW_KEY_LEFT -> "左方向键";
            case GLFW.GLFW_KEY_RIGHT -> "右方向键";
            default -> "键码" + code;
        };
    }

    /** 可绑定的主键候选列表（字母、数字、方向键、F1-F12、空格等），用于下拉框选择。 */
    public static int[] candidateKeyCodes() {
        int[] arr = new int[26 + 10 + 12 + 10];
        int i = 0;
        for (int k = GLFW.GLFW_KEY_A; k <= GLFW.GLFW_KEY_Z; k++) arr[i++] = k;
        for (int k = GLFW.GLFW_KEY_0; k <= GLFW.GLFW_KEY_9; k++) arr[i++] = k;
        for (int k = GLFW.GLFW_KEY_F1; k <= GLFW.GLFW_KEY_F12; k++) arr[i++] = k;
        arr[i++] = -1; // 禁用
        arr[i++] = GLFW.GLFW_KEY_SPACE;
        arr[i++] = GLFW.GLFW_KEY_UP;
        arr[i++] = GLFW.GLFW_KEY_DOWN;
        arr[i++] = GLFW.GLFW_KEY_LEFT;
        arr[i++] = GLFW.GLFW_KEY_RIGHT;
        arr[i++] = GLFW.GLFW_KEY_LEFT_BRACKET;
        arr[i++] = GLFW.GLFW_KEY_RIGHT_BRACKET;
        arr[i++] = GLFW.GLFW_KEY_COMMA;
        arr[i++] = GLFW.GLFW_KEY_PERIOD;
        return java.util.Arrays.copyOf(arr, i);
    }

    public static void save() {
        try {
            Files.createDirectories(CFG_PATH.getParent());
            Files.writeString(CFG_PATH, GSON.toJson(thisSnapshot()), StandardCharsets.UTF_8);
        } catch (IOException ignored) {
        }
    }

    private static Combo[] thisSnapshot() {
        return new Combo[]{toggleCombo, renderCombo, searchCombo, borderFaceCombo};
    }

    public static void load() {
        try {
            if (!Files.exists(CFG_PATH)) { save(); return; }
            Combo[] arr = GSON.fromJson(Files.readString(CFG_PATH, StandardCharsets.UTF_8), Combo[].class);
            if (arr != null && arr.length == 4) {
                for (Combo c : arr) if (c != null) c.lastDown = false;
                toggleCombo = arr[0]; renderCombo = arr[1]; searchCombo = arr[2]; borderFaceCombo = arr[3];
            }
        } catch (Exception ignored) {
        }
    }
}
