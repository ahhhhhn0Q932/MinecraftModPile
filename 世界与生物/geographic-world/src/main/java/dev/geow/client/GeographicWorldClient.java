package dev.geow.client;

import dev.geow.geo.ClimateMath;
import dev.geow.geo.LatitudeMath;
import dev.geow.geo.SolarGeometry;
import dev.geow.geo.VegetationMath;
import dev.geow.world.GeoWorldParams;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.Text;

/** 客户端：多行地理 HUD（纬度、季节/雨季旱季、当地太阳高度角），仅 5 个预设位置，背景不透明。 */
public class GeographicWorldClient implements ClientModInitializer {

    @Override
    public void onInitializeClient() {
        GeoClientState.register();
        registerClientCommands();

        HudRenderCallback.EVENT.register((ctx, tickDelta) -> {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc.player == null || mc.options.hudHidden || mc.options.debugEnabled) return;
            if (mc.currentScreen != null) return;
            if (mc.world == null) return;

            GeoWorldParams p = GeoClientState.get();
            double x = mc.player.getX(), z = mc.player.getZ();
            double phi = LatitudeMath.latitudeDeg(z, p.cycleL, p.zOffset());
            long tod = mc.world.getTimeOfDay();
            double doy = (((tod / 24000L) % (long) p.yearDays) + (long) p.yearDays) % (long) p.yearDays;

            String dir = phi >= 0 ? "N" : "S";
            String l1 = String.format("纬度 %.2f°%s | 海拔Y=%d", Math.abs(phi), dir, (int) mc.player.getY());

            String season;
            if (VegetationMath.isTropicalSeasonLabel(phi)) {
                season = VegetationMath.isWetSeasonTropical(phi, doy) ? "雨季（热带）" : "旱季（热带）";
            } else {
                double ld = (phi >= 0) ? doy : (doy + p.yearDays / 2.0) % p.yearDays;
                if (ld < 24) season = "春季";
                else if (ld < 48) season = "夏季";
                else if (ld < 72) season = "秋季";
                else season = "冬季";
            }
            double delta = p.obliquityDeg * Math.sin(2 * Math.PI * doy / p.yearDays);
            double hs = ((tod - 6000.0) / 1000.0) * 15.0 + 360.0 * x / p.lonCycleL;
            double sunAlt = SolarGeometry.solarAltitudeDeg(phi, delta, hs);
            String l2 = String.format("%s | 太阳高度 %.1f°", season, sunAlt);

            int w = Math.max(mc.textRenderer.getWidth(l1), mc.textRenderer.getWidth(l2)) + 12;
            int h = 32;
            int[] pos = presetPos(dev.geow.GeoConfig.get().hudPresetPos, mc.getWindow().getScaledWidth(), mc.getWindow().getScaledHeight(), w, h);

            if (dev.geow.GeoConfig.get().hudOpaqueBackground) {
                ctx.fill(pos[0], pos[1], pos[0] + w, pos[1] + h, 0xFF17191D);
            }
            ctx.drawText(mc.textRenderer, l1, pos[0] + 6, pos[1] + 4, 0xFFF2F4F8, false);
            ctx.drawText(mc.textRenderer, l2, pos[0] + 6, pos[1] + 16, 0xFFD8E6FF, false);
        });
    }

    static int[] presetPos(int preset, int sw, int sh, int w, int h) {
        switch (preset) {
            case 1: return new int[]{6, sh - h - 24}; // 避开快捷栏
            case 2: return new int[]{sw - w - 6, 6};
            case 3: return new int[]{sw - w - 6, sh - h - 24};
            case 4: return new int[]{(sw - w) / 2, 6};
            default: return new int[]{6, 6};
        }
    }

    private void registerClientCommands() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            dispatcher.register(ClientCommandManager.literal("geo")
                    .executes(ctx -> {
                        ctx.getSource().sendFeedback(Text.literal("[GeographicWorld] 提示：/geo info 查看当地气候太阳详情，/geo tp <纬度> 按纬度传送，开档界面点「地理世界设置」改尺度。"));
                        return 1;
                    }));
        });
    }
}
