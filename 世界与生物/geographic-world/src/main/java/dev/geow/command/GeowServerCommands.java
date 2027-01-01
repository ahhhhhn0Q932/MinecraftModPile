package dev.geow.command;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import dev.geow.geo.GeoConstants;
import dev.geow.geo.LatitudeMath;
import dev.geow.geo.SolarGeometry;
import dev.geow.geo.VegetationMath;
import dev.geow.world.GeoWorldParams;
import dev.geow.world.GeoWorldState;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.Heightmap;

/** 服务端命令 /geo：info、tp（按纬度传送到当前经度对应的目标纬度 z 位置）、time。 */
public final class GeowServerCommands {
    private GeowServerCommands() {}

    public static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            dispatcher.register(CommandManager.literal("geo")
                    .then(CommandManager.literal("info").executes(ctx -> {
                        ServerCommandSource src = ctx.getSource();
                        GeoWorldParams p = GeoWorldState.get(src.getWorld());
                        double x = src.getPosition().x, z = src.getPosition().z;
                        double phi = LatitudeMath.latitudeDeg(z, p.cycleL, p.zOffset());
                        double doy = (((src.getWorld().getTimeOfDay() / 24000L) % (long) p.yearDays) + (long) p.yearDays) % (long) p.yearDays;
                        double delta = p.obliquityDeg * Math.sin(2 * Math.PI * doy / p.yearDays);
                        double hs = ((src.getWorld().getTimeOfDay() - 6000.0) / 1000.0) * 15.0 + 360.0 * x / p.lonCycleL;
                        double alt = SolarGeometry.solarAltitudeDeg(phi, delta, hs);
                        double tBase = dev.geow.geo.ClimateMath.temperatureC(phi, doy, 0.2, 0, 0);
                        src.sendFeedback(() -> Text.literal(String.format(
                                "[GeographicWorld] φ=%.2f°  年积日=%.1f  太阳赤纬=%.2f°  当地太阳高度角=%.2f°  纬度均温≈%.1f℃\n世界锁定参数：L=%d 出生纬度=%.1f° 一年=%d天 黄赤交角=%.2f°",
                                phi, doy, delta, alt, tBase, (int) p.cycleL, p.spawnLatDeg, (int) p.yearDays, p.obliquityDeg)), false);
                        return 1;
                    }))
                    .then(CommandManager.literal("peak").executes(ctx -> {
                        ServerCommandSource src = ctx.getSource();
                        var ent = src.getEntity();
                        if (ent == null) return 0;
                        var world = src.getWorld();
                        GeoWorldParams p = GeoWorldState.get(world);
                        long seed = world.getSeed();
                        int px = (int) ent.getX(), pz = (int) ent.getZ();
                        double bestH = -1; int bestX = px, bestZ = pz;
                        // 在周围 16,000 格内寻找最高峰（分两层粗搜 200 格步长）
                        for (int r = 400; r <= 16000; r += 400) {
                            for (int a = 0; a < 16; a++) {
                                double ang = a * Math.PI / 8.0;
                                int x = px + (int) Math.round(r * Math.cos(ang));
                                int z = pz + (int) Math.round(r * Math.sin(ang));
                                double h = dev.geow.worldgen.chunk.GeoHeightMath.surfaceHeight(x, z, seed, -58, world.getTopY() - 4, 0.45);
                                if (h > bestH) { bestH = h; bestX = x; bestZ = z; }
                            }
                        }
                        // 在最高点周边±300 精细找峰顶
                        for (int dx = -300; dx <= 300; dx += 25) {
                            for (int dz = -300; dz <= 300; dz += 25) {
                                double h = dev.geow.worldgen.chunk.GeoHeightMath.surfaceHeight(bestX + dx, bestZ + dz, seed, -58, world.getTopY() - 4, 0.45);
                                if (h > bestH) { bestH = h; bestX += 0; bestZ += 0; int tx = bestX + dx, tz = bestZ + dz; bestX = tx; bestZ = tz; }
                            }
                        }
                        final int fx = bestX, fz = bestZ;
                        ChunkPosLoader.loadChunkAt(world, fx, fz);
                        int topY = world.getTopY(net.minecraft.world.Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, fx, fz);
                        double lat = LatitudeMath.latitudeDeg(fz, p.cycleL, p.zOffset());
                        ent.requestTeleport(fx + 0.5, topY + 2.0, fz + 0.5);
                        double finalBestH = bestH;
                        src.sendFeedback(() -> Text.literal(String.format("[GeographicWorld] 已传送至附近最高峰顶：(%d, %d) 海拔 Y≈%d（真实等效 %.0f 米），纬度 %.1f°", fx, fz, (int) finalBestH, (finalBestH - 64) * 16, lat)), false);
                        return 1;
                    }))
                    .then(CommandManager.literal("map")
                            .then(CommandManager.argument("half", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1000, 60000))
                                    .executes(ctx -> {
                                        var src = ctx.getSource();
                                        var ent = src.getEntity();
                                        var world = src.getWorld();
                                        int cx = ent != null ? (int) ent.getX() : 0;
                                        int cz = ent != null ? (int) ent.getZ() : 0;
                                        int half = com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(ctx, "half");
                                        GeoWorldParams p = GeoWorldState.get(world);
                                        long seed = world.getSeed();
                                        src.sendFeedback(() -> Text.literal("[GeographicWorld] 正在解析计算 ±" + half + " 格地形图（不加载区块）..."), false);
                                        Thread t = new Thread(() -> {
                                            try {
                                                java.io.File dir = new java.io.File("/sdcard/Download/DSH-Go");
                                                dir.mkdirs();
                                                java.io.File out = new java.io.File(dir, "geow-map-" + seed + "-pm" + half + ".png");
                                                dev.geow.map.GeoTerrainMapRenderer.render(out, cx, cz, half, 1024, seed, p.cycleL, p.spawnLatDeg);
                                                src.getServer().execute(() -> src.sendFeedback(() -> Text.literal("[GeographicWorld] 地形图已生成: " + out.getAbsolutePath() + "（白十字=你，红三角=最高峰，白线=纬线）"), false));
                                            } catch (Throwable e) {
                                                src.getServer().execute(() -> src.sendFeedback(() -> Text.literal("[GeographicWorld] 地图生成失败: " + e), false));
                                            }
                                        }, "GeowMap");
                                        t.setDaemon(true);
                                        t.start();
                                        return 1;
                                    })))
                    .then(CommandManager.literal("biome").executes(ctx -> {
                        var src = ctx.getSource();
                        var ent = src.getEntity();
                        var world = src.getWorld();
                        int cx = ent != null ? (int) ent.getX() : 0;
                        int cz = ent != null ? (int) ent.getZ() : 0;
                        GeoWorldParams p = GeoWorldState.get(world);
                        long seed = world.getSeed();
                        java.util.Map<String, Integer> hist = new java.util.TreeMap<>();
                        for (int dx = -1000; dx <= 1000; dx += 100)
                            for (int dz = -1000; dz <= 1000; dz += 100) {
                                String k = dev.geow.worldgen.biome.GeoBiomeSource.classifyKeyStatic(cx + dx, cz + dz, seed, p.cycleL, p.spawnLatDeg);
                                hist.merge(k, 1, Integer::sum);
                            }
                        StringBuilder sb = new StringBuilder("[GeographicWorld] 周围±1000格群系采样: ");
                        hist.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue())
                                .forEach(e -> sb.append(e.getKey()).append("×").append(e.getValue()).append(" "));
                        String msg = sb.toString();
                        src.sendFeedback(() -> Text.literal(msg), false);
                        return 1;
                    }))
                    .then(CommandManager.literal("tp")
                            .then(CommandManager.argument("latitude", DoubleArgumentType.doubleArg(-89.5, 89.5))
                                    .executes(ctx -> teleport(ctx.getSource(), DoubleArgumentType.getDouble(ctx, "latitude"), 1))
                                    .then(CommandManager.argument("branch", StringArgumentType.word())
                                            .executes(ctx -> {
                                                String b = StringArgumentType.getString(ctx, "branch").toLowerCase();
                                                int br = (b.equals("2") || b.equals("south")) ? 2 : 1;
                                                return teleport(ctx.getSource(), DoubleArgumentType.getDouble(ctx, "latitude"), br);
                                            }))))
            );
        });
    }

    private static final class ChunkPosLoader {
        static void loadChunkAt(net.minecraft.server.world.ServerWorld world, int x, int z) {
            world.getChunkManager().getChunk(x >> 4, z >> 4, net.minecraft.world.chunk.ChunkStatus.FULL, true);
        }
    }

    private static int teleport(ServerCommandSource src, double lat, int branch) {
        GeoWorldParams p = GeoWorldState.get(src.getWorld());
        var entity = src.getEntity();
        if (entity == null) {
            src.sendFeedback(() -> Text.literal("[GeographicWorld] 请由玩家执行传送命令"), false);
            return 0;
        }
        double zTarget = LatitudeMath.zOfLatitude(lat, branch, p.cycleL, p.zOffset());
        double xCur = entity.getX();
        var world = src.getWorld();
        int xi = (int) Math.round(xCur), zi = (int) Math.round(zTarget);
        // 安全传送：使用 Heightmap.WORLD_SURFACE 找地表，同时保证未加载区块可加载
        BlockPos topPos = new BlockPos(xi, world.getTopY() - 2, zi);
        int safeY = world.getTopY(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, xi, zi) + 1;
        if (safeY < world.getBottomY() + 2 || safeY > world.getTopY() - 2) safeY = 80;
        double zFinal = (branch == 1) ? zTarget : zTarget; // 精确落在目标纬度
        entity.requestTeleport(xi + 0.5, safeY, zi + 0.5);
        double phiGot = LatitudeMath.latitudeDeg(zFinal, p.cycleL, p.zOffset());
        double finalLat = phiGot;
        src.sendFeedback(() -> Text.literal(String.format("[GeographicWorld] 已传送至目标纬度 %.2f° 附近（实际 z=%d 纬度=%.2f°，分支%d）", lat, zi, finalLat, branch)), false);
        return 1;
    }
}
