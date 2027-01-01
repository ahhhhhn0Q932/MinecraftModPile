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
    private static int tickCounter = 0;
    private static long lastHudKey = Long.MIN_VALUE, lastHudBucket = Long.MIN_VALUE;
    private static dev.geow.worldgen.climate.GeographyField.Sample cachedGs = null;

    @Override
    public void onInitializeClient() {
        GeoClientState.register();
        FoliageSeasonColors.register();
        registerClientCommands();

        // Xaero 地图联动：每 5 秒检查纬度线跨越与初始参考路标（自动持久去重）
        final boolean[] markedOnce = {false};
        final double[] lastLatBucket = {9999.0};
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (mc.player == null || mc.world == null) return;
            dev.geow.geo.LatitudeMath.class.getName(); // 保持类加载
            tickCounter++;
            if (tickCounter % 100 != 0) return;
            var p = GeoClientState.get();
            double phi = LatitudeMath.latitudeDeg(mc.player.getZ(), p.cycleL, p.zOffset());
            if (!markedOnce[0] && dev.geow.compat.XaeroMapIntegration.isMinimapLoaded()) {
                int n = dev.geow.compat.XaeroMapIntegration.markLatitudeLinesForPlayer(mc.player.getX(), p);
                if (n > 0) {
                    markedOnce[0] = true;
                    mc.player.sendMessage(Text.literal("[GeographicWorld] 已在 Xaero 地图标记 赤道/回归线/极圈 等 " + n + " 个纬度参考点（按 M 或 M 键全屏地图查看）"), false);
                }
            }
            double bucket = Math.floor(phi / 10.0) * 10.0; // 每跨越 10° 纬度带边界自动打一个探索路标
            if (Math.abs(bucket - lastLatBucket[0]) >= 10.0 && lastLatBucket[0] != 9999.0) {
                if (dev.geow.compat.XaeroMapIntegration.isMinimapLoaded()) {
                    dev.geow.compat.XaeroMapIntegration.onLatitudeCrossed(
                            String.format("跨越 %.0f°纬带", bucket), (int) mc.player.getX(), (int) mc.player.getY(), (int) mc.player.getZ(), 0x88CCFF);
                }
            }
            lastLatBucket[0] = bucket;
        });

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

            String season;
            if (VegetationMath.isTropicalSeasonLabel(phi)) {
                season = VegetationMath.isWetSeasonTropical(phi, doy) ? "雨季" : "旱季";
            } else {
                double ld = (phi >= 0) ? doy : (doy + p.yearDays / 2.0) % p.yearDays;
                if (ld < 24) season = "春";
                else if (ld < 48) season = "夏";
                else if (ld < 72) season = "秋";
                else season = "冬";
            }
            double delta = p.obliquityDeg * Math.sin(2 * Math.PI * doy / p.yearDays);
            double hs = ((tod - 6000.0) / 1000.0) * 15.0 + 360.0 * x / p.lonCycleL;
            double sunAlt = SolarGeometry.solarAltitudeDeg(phi, delta, hs);
            String dir = phi >= 0 ? "N" : "S";
            int groundY = mc.world.getTopY(net.minecraft.world.Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, (int) x, (int) z);
            boolean debug = dev.geow.GeoConfig.get().hudDebugMode;
            String l1 = String.format("%.1f°%s Y%d(%d) %s 日%.0f°", Math.abs(phi), dir, (int) mc.player.getY(), groundY, season, sunAlt);
            long seed = dev.geow.worldgen.GeoSeedHolder.getSeed();
            // 性能缓存：按 4格 quart 桶 + 半天 doy 桶缓存气候样本（跨桶才重算，避免每帧数千次板块采样）
            long hudBucket = (long) (doy * 2);
            long hudKey = (((long) ((int) x >> 2)) << 32) ^ ((long) ((int) z >> 2) & 0xFFFFFFFFL);
            var gs = (hudKey == lastHudKey && hudBucket == lastHudBucket && cachedGs != null)
                    ? cachedGs
                    : dev.geow.worldgen.biome.GeoBiomeSource.sampleFull((int) x, (int) z, seed, p.cycleL, p.spawnLatDeg, p.yearDays, p.obliquityDeg, doy);
            lastHudKey = hudKey; lastHudBucket = hudBucket; cachedGs = gs;
            String key = gs.biomeKey();
            String l2 = dev.geow.worldgen.biome.GeoBiomeSource.naturalBandCN(key) + "·" + gs.climateType();
            String l3 = String.format("T%.1f°C P%.0fmm 风(%.1f,%.1f)", gs.tMean(), gs.precipMm(), gs.windX(), gs.windZ());
            int cellX = (int) Math.floor(x / 3000.0), cellZ = (int) Math.floor(z / 3000.0);
            var cell = dev.geow.geo.PlateMath.plateAt(cellX, cellZ, 3000.0, seed);
            String l4 = String.format("单元(%d,%d) %s 基Y%.0f", cellX, cellZ, cell.oceanic() ? "洋壳" : "陆壳", cell.baseHeightY());

            double dayLen = SolarGeometry.dayLengthHours(phi, delta);
            String l5 = String.format("昼长%.1fh 直射%.1f° 时区%+d", dayLen, delta, (int) Math.floor(24.0 * x / p.lonCycleL));
            double localHour = (((tod - 6000.0) / 1000.0 + 6) % 24 + 24) % 24;
            String l6 = String.format("地方时%.1fh doy%.0f L%.0f", localHour, doy, p.cycleL);
            int w = Math.max(Math.max(mc.textRenderer.getWidth(l1), mc.textRenderer.getWidth(l2)),
                    Math.max(mc.textRenderer.getWidth(l3), mc.textRenderer.getWidth(l4)));
            if (debug) w = Math.max(w, Math.max(mc.textRenderer.getWidth(l5), mc.textRenderer.getWidth(l6)));
            w += 12;
            int h = debug ? 74 : 30;
            int[] pos = HudLayoutAvoider.resolvePosition(
                    dev.geow.GeoConfig.get().hudPresetPos,
                    dev.geow.GeoConfig.get().hudAutoAvoid,
                    mc.getWindow().getScaledWidth(), mc.getWindow().getScaledHeight(), w, h);

            if (dev.geow.GeoConfig.get().hudOpaqueBackground) {
                ctx.fill(pos[0], pos[1], pos[0] + w, pos[1] + h, 0xFF17191D);
            }
            ctx.drawText(mc.textRenderer, l1, pos[0] + 6, pos[1] + 4, 0xFFF2F4F8, false);
            ctx.drawText(mc.textRenderer, l2, pos[0] + 6, pos[1] + 15, 0xFFB8E6B0, false);
            if (debug) {
                ctx.drawText(mc.textRenderer, l3, pos[0] + 6, pos[1] + 26, 0xFFD8E6FF, false);
                ctx.drawText(mc.textRenderer, l4, pos[0] + 6, pos[1] + 37, 0xFFE0D0A0, false);
                ctx.drawText(mc.textRenderer, l5, pos[0] + 6, pos[1] + 48, 0xFFC9D4E8, false);
                ctx.drawText(mc.textRenderer, l6, pos[0] + 6, pos[1] + 59, 0xFFC9D4E8, false);
            }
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
                        ctx.getSource().sendFeedback(Text.literal("[GeographicWorld] /geo info 详情 | /geo tp <纬度> 传送 | /geo mark <名称> 添加 Xaero 路标 | /geo latlines 标出赤道/回归线/极圈"));
                        return 1;
                    })
                    .then(ClientCommandManager.literal("mark")
                            .then(ClientCommandManager.argument("name", com.mojang.brigadier.arguments.StringArgumentType.greedyString())
                                    .executes(ctx -> {
                                        MinecraftClient mc = MinecraftClient.getInstance();
                                        if (mc.player == null) return 0;
                                        String name = com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "name");
                                        boolean ok = dev.geow.compat.XaeroMapIntegration.upsertWaypoint(name, name.substring(0, 1),
                                                (int) mc.player.getX(), (int) mc.player.getY(), (int) mc.player.getZ(), 0xFFD966);
                                        ctx.getSource().sendFeedback(Text.literal(ok ? "[GeographicWorld] 已在 Xaero 地图标记：「" + name + "」" : "[GeographicWorld] 未检测到 Xaero 小地图或地图未就绪，安装后可正常使用。"));
                                        return ok ? 1 : 0;
                                    })))
                    .then(ClientCommandManager.literal("map")
                            .then(ClientCommandManager.argument("half", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1000, 60000))
                                    .executes(ctx -> { ctx.getSource().sendFeedback(Text.literal("[GeographicWorld] 已转发服务端生成地图...")); return 1; })))
                    .then(ClientCommandManager.literal("biome").executes(ctx -> { ctx.getSource().sendFeedback(Text.literal("[GeographicWorld] 采样中...")); return 1; }))
                    .then(ClientCommandManager.literal("peak").executes(ctx -> { ctx.getSource().sendFeedback(Text.literal("[GeographicWorld] 传送中...")); return 1; }))
                    .then(ClientCommandManager.literal("tp")
                            .then(ClientCommandManager.argument("lat", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg(-90, 90))
                                    .executes(ctx -> { ctx.getSource().sendFeedback(Text.literal("[GeographicWorld] 传送中...")); return 1; })))
                    .then(ClientCommandManager.literal("latlines").executes(ctx -> {
                        var p = GeoClientState.get();
                        double x = MinecraftClient.getInstance().player != null ? MinecraftClient.getInstance().player.getX() : 0;
                        int n = dev.geow.compat.XaeroMapIntegration.markLatitudeLinesForPlayer(x, p);
                        ctx.getSource().sendFeedback(Text.literal(n > 0 ? "[GeographicWorld] 已在 Xaero 地图标出 " + n + " 条纬度参考线位置。" : "[GeographicWorld] 未安装 Xaero 小地图，无法标记。"));
                        return n > 0 ? 1 : 0;
                    })));
        });
    }
}
