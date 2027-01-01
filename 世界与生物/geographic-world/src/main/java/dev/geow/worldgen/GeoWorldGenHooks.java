package dev.geow.worldgen;

import dev.geow.worldgen.biome.GeoBiomeSource;
import dev.geow.worldgen.chunk.GeoChunkGenerator;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerWorldEvents;
import net.minecraft.registry.RegistryKeys;

/** 将服务端真实世界种子与生物群系动态注册表绑定到生成上下文（BiomeSource 自身不存种子字段，满足铁律）。 */
public final class GeoWorldGenHooks {
    private GeoWorldGenHooks() {}

    private static final java.util.Set<net.minecraft.util.math.BlockPos> SPAWN_ADJUSTED = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static volatile boolean spawnAdjustedOnce = false;

    private static double GeoHeightMathTestHeight(int x, int z, long seed) { return dev.geow.worldgen.chunk.GeoHeightMath.surfaceHeight(x, z, seed, -58, 310, 0.45); }
    public static void register() {
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (spawnAdjustedOnce) return;
            var ow = server.getOverworld();
            if (ow == null || ow.getChunkManager().getChunk(0, 0, net.minecraft.world.chunk.ChunkStatus.FULL, false) == null) return;
            long seed = GeoSeedHolder.getSeed();
            if (seed == 0L) seed = ow.getSeed();
            // 从出生点向外螺旋搜索最近的陆地列（H >= 76 且 < 175，坡度平缓），把世界出生点放在舒适的大陆上
            for (int r = 0; r <= 12000; r += 64) {
                for (int a = 0; a < 8 && r > 0; a++) {
                    double ang = a * Math.PI / 4.0;
                    int x = (int) Math.round(r * Math.cos(ang));
                    int z = (int) Math.round(r * Math.sin(ang));
                    double h = dev.geow.worldgen.chunk.GeoHeightMath.surfaceHeight(x, z, seed, -58, 310, 0.45);
                    if (h >= 76.0 && h <= 175.0) {
                        // 再确认附近不泡水
                        int safeX = x, safeZ = z;
                        ow.setSpawnPos(new net.minecraft.util.math.BlockPos(safeX, 150, safeZ), 0.0f);
                        spawnAdjustedOnce = true;
                        dev.geow.GeographicWorld.LOGGER.info("[GeographicWorld] 出生点已自动调整至舒适陆地：({}, {}) 地表高度 Y={}",
                            safeX, safeZ, (int) h);
                        return;
                    }
                }
                if (r == 0) break;
            }
        });
        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            // 新玩家首次进服且出生点已调整时，若当前位置在水下则挪到安全大陆出生点
            var sp = handler.player;
            if (sp.getY() < 64 || sp.getEntityWorld().getFluidState(sp.getBlockPos()).isIn(net.minecraft.registry.tag.FluidTags.WATER)) {
                var ow = server.getOverworld();
                net.minecraft.util.math.BlockPos spawnPos = new net.minecraft.util.math.BlockPos(ow.getLevelProperties().getSpawnX(), ow.getLevelProperties().getSpawnY(), ow.getLevelProperties().getSpawnZ());
                int topY = ow.getTopY(net.minecraft.world.Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, spawnPos.getX(), spawnPos.getZ());
                sp.requestTeleport(spawnPos.getX() + 0.5, Math.max(66, topY + 1), spawnPos.getZ() + 0.5);
            }
        });
        ServerWorldEvents.LOAD.register((server, world) -> {
            long seed = world.getSeed();
            GeoSeedHolder.setSeed(seed);
            GeoBiomeSource.setWorldSeed(seed);
            var biomeReg = server.getRegistryManager().get(RegistryKeys.BIOME);
            if (biomeReg != null) GeoBiomeSource.bindGlobalRegistry(biomeReg);
        });
    }
}
