package dev.geow.client;

import dev.geow.GeoConfig;
import dev.geow.geo.LatitudeMath;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.Text;

/** Step 0 客户端入口：只读纬度 HUD（5 个预设位置不拖动，背景开启时不透明实色）与 /geo 查询。 */
public class GeographicWorldClient implements ClientModInitializer {

    @Override
    public void onInitializeClient() {
        registerClientCommands();

        HudRenderCallback.EVENT.register((drawContext, tickDelta) -> {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc.player == null || false) return;
            if (mc.currentScreen != null) return;

            GeoConfig cfg = GeoConfig.get();
            double z = mc.player.getZ();
            double phi = LatitudeMath.latitudeDeg(z, cfg.cycleL, cfg.zOffset());
            String dir = phi >= 0 ? "N" : "S";
            String text = String.format("纬度 %.2f°%s  |  Z=%d", Math.abs(phi), dir, (int) z);

            int w = mc.textRenderer.getWidth(text) + 10;
            int h = 16;
            int[] pos = presetPos(cfg.hudPresetPos, mc.getWindow().getScaledWidth(), mc.getWindow().getScaledHeight(), w, h);

            if (cfg.hudOpaqueBackground) {
                drawContext.fill(pos[0], pos[1], pos[0] + w, pos[1] + h, 0xFF1B1D20);
            }
            drawContext.drawText(mc.textRenderer, text, pos[0] + 5, pos[1] + 4, 0xFFF2F4F8, false);
        });
    }

    static int[] presetPos(int preset, int sw, int sh, int w, int h) {
        switch (preset) {
            case 1: return new int[]{6, sh - h - 6};
            case 2: return new int[]{sw - w - 6, 6};
            case 3: return new int[]{sw - w - 6, sh - h - 6};
            case 4: return new int[]{(sw - w) / 2, 6};
            default: return new int[]{6, 6};
        }
    }

    private void registerClientCommands() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            dispatcher.register(ClientCommandManager.literal("geo")
                    .executes(ctx -> {
                        GeoConfig c = GeoConfig.get();
                        ctx.getSource().sendFeedback(Text.literal(
                                "[GeographicWorld] Step 0 v0.0.1 运行中（本阶段不改世界地形）。默认参数：L=" + (int) c.cycleL
                                        + "，一年 " + (int) c.yearDays + " 天，物理风场=" + (c.physicalWindEnabled ? "开" : "关")
                                        + " | 参数可在 ModMenu 中修改。"));
                        return 1;
                    }));
        });
    }
}
