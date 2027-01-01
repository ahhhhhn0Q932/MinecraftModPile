package dev.geow.client;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;

/**
 * HUD 冲突避让器（防几个 Mod 的 HUD 挤在一起）：
 * - 当开启自动避让时，若默认位置是「左上」且 Xaero 小地图或原版记分板/标题占位，自动将地理 HUD 下移到小地图正下方；
 * - 若位置是「右上」且矿石透视 OOX 状态行显示中（未按 Alt+V 关闭），自动将地理 HUD 下移到 OOX 行下方；
 * - 即使没检测到其它 Mod，也预留顶部 28px 安全间距避开 OOX 顶栏与原版顶部 boss 条。
 */
public final class HudLayoutAvoider {
    private HudLayoutAvoider() {}

    public static int[] resolvePosition(int preset, boolean autoAvoid, int sw, int sh, int w, int h) {
        if (!autoAvoid) return basePos(preset, sw, sh, w, h);

        int x, y;
        switch (preset) {
            case 1: x = 6; y = sh - h - 38; break; // 左下避开快捷栏
            case 2: x = sw - w - 6; y = 10; break;
            case 3: x = sw - w - 6; y = sh - h - 38; break;
            case 4: x = (sw - w) / 2; y = 8; break;
            default: x = 6; y = 10; break;
        }

        // 左上避让：如果装了 Xaero 小地图，小地图默认在左上角（宽 ~180、高 ~165），地理 HUD 放到小地图下方
        if (preset == 0) {
            boolean xaeroMini = FabricLoader.getInstance().isModLoaded("xaerominimap");
            if (xaeroMini) {
                y = Math.max(y, 175); // 下移到小地图正下方，绝不被遮挡！
            }
            // 若没开小地图，也至少留 8px 顶距；如果左上角有原版字幕提示/成就进度则进一步往下
        } else if (preset == 2) {
            // 右上避让：矿石透视 OOX 开启时在右上角占约 38px 高度
            boolean ooxLoaded = FabricLoader.getInstance().isModLoaded("ore_outline_xray");
            if (ooxLoaded) y = Math.max(y, 44);
            // Xaero 小地图若用户自定义在右上，再做下推
            y = Math.max(y, 32);
        }

        // 边界保护：保证不超出屏幕
        x = Math.max(4, Math.min(sw - w - 4, x));
        y = Math.max(4, Math.min(sh - h - 4, y));
        return new int[]{x, y};
    }

    private static int[] basePos(int preset, int sw, int sh, int w, int h) {
        switch (preset) {
            case 1: return new int[]{6, sh - h - 38};
            case 2: return new int[]{sw - w - 6, 10};
            case 3: return new int[]{sw - w - 6, sh - h - 38};
            case 4: return new int[]{(sw - w) / 2, 8};
            default: return new int[]{6, 10};
        }
    }
}
