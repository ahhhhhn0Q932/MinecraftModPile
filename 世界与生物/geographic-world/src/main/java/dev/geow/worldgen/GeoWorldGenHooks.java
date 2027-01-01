package dev.geow.worldgen;

import dev.geow.worldgen.biome.GeoBiomeSource;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerWorldEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.block.Blocks;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.Heightmap;

/** 将服务端真实世界种子与生物群系动态注册表绑定到生成上下文，并提供可靠的干燥陆地出生点保护。 */
public final class GeoWorldGenHooks {
    private GeoWorldGenHooks() {}

    private static volatile boolean spawnAdjustedThisServer = false;
    private static volatile BlockPos safeLandSpawn = null;
    private static final Set<UUID> welcomedPlayers = ConcurrentHashMap.newKeySet();

    public static void register() {
        ServerWorldEvents.LOAD.register((server, world) -> {
            if (world.getRegistryKey().equals(net.minecraft.world.World.OVERWORLD)) {
                spawnAdjustedThisServer = false;
                safeLandSpawn = null;
                welcomedPlayers.clear();
            }
            long seed = world.getSeed();
            GeoSeedHolder.setSeed(seed);
            GeoBiomeSource.setWorldSeed(seed);
            var biomeReg = server.getRegistryManager().get(RegistryKeys.BIOME);
            if (biomeReg != null) GeoBiomeSource.bindGlobalRegistry(biomeReg);
        });

        // 每个 tick 尝试寻找距离原始出生点最近的陆地出生点（在区块已生成后）
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (spawnAdjustedThisServer) return;
            ServerWorld ow = server.getOverworld();
            if (ow == null) return;
            // 必须出生点附近区块已经生成完整
            int cx = ow.getLevelProperties().getSpawnX() >> 4, cz = ow.getLevelProperties().getSpawnZ() >> 4;
            if (ow.getChunkManager().getChunk(cx, cz, net.minecraft.world.chunk.ChunkStatus.FULL, false) == null) return;
            BlockPos found = findDryLand(ow, ow.getLevelProperties().getSpawnX(), ow.getLevelProperties().getSpawnZ(), 2400);
            if (found != null) {
                safeLandSpawn = found;
                spawnAdjustedThisServer = true;
                ow.setSpawnPos(found, 0.0f);
                dev.geow.GeographicWorld.LOGGER.info("[GeographicWorld] 世界出生点已固定在干燥陆地：({}, {}, {})", found.getX(), found.getY(), found.getZ());
            } else {
                // 出生点周围 2.4km 内确实全是海洋：标记已尝试但保留，等新玩家进服时再做一次大范围 10km 搜索
                spawnAdjustedThisServer = true;
            }
        });

        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            ServerPlayerEntity sp = handler.player;
            if (welcomedPlayers.add(sp.getUuid())) {
                // 新玩家第一次进入：判断当前位置是否泡在水里，如果是则传送到干燥陆地
                boolean inWater = isWet(owFor(sp), sp.getBlockPos()) || sp.getEntityWorld().getFluidState(sp.getBlockPos()).isIn(net.minecraft.registry.tag.FluidTags.WATER);
                if (inWater) {
                    BlockPos target = safeLandSpawn != null ? safeLandSpawn : findDryLand(owFor(sp), (int) sp.getX(), (int) sp.getZ(), 10000);
                    if (target != null) {
                        sp.requestTeleport(target.getX() + 0.5, target.getY() + 1.0, target.getZ() + 0.5);
                        dev.geow.GeographicWorld.LOGGER.info("[GeographicWorld] 已将落水出生玩家移至干燥陆地 ({}, {}, {})", target.getX(), target.getY(), target.getZ());
                    }
                }
            }
        });
    }

    private static ServerWorld owFor(ServerPlayerEntity sp) {
        return (ServerWorld) sp.getEntityWorld();
    }

    private static boolean isWet(ServerWorld world, BlockPos pos) {
        int top = world.getTopY(Heightmap.Type.WORLD_SURFACE, pos.getX(), pos.getZ());
        // 最高非空气方块是水，或该列低于海平面且有水覆盖 → 判定泡水
        BlockPos waterCheck = new BlockPos(pos.getX(), top - 1, pos.getZ());
        var fluid = world.getFluidState(waterCheck);
        return fluid.isIn(net.minecraft.registry.tag.FluidTags.WATER) || pos.getY() < 63;
    }

    /** 在指定中心周围 maxRadius 内按螺旋圈找干燥陆地（顶面不是水/岩浆、高度 >= 海平面+2） */
    private static BlockPos findDryLand(ServerWorld world, int centerX, int centerZ, int maxRadius) {
        int minY = world.getBottomY();
        // 先检查中心列本身是否干燥
        for (int r = 0; r <= maxRadius; r += 32) {
            for (int dx = -r; dx <= r; dx += (r == 0 ? 32 : 32)) {
                for (int dz = -r; dz <= r; dz += (r == 0 ? 32 : 32)) {
                    if (r > 0 && Math.abs(dx) != r && Math.abs(dz) != r) continue;
                    int x = centerX + dx, z = centerZ + dz;
                    int topY = world.getTopY(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, x, z);
                    if (topY <= 64 || topY >= 220) continue;
                    BlockPos topBlock = new BlockPos(x, topY - 1, z);
                    var st = world.getBlockState(topBlock);
                    if (st.isAir() || !st.getFluidState().isEmpty()) continue;
                    if (st.isOf(Blocks.WATER) || st.isOf(Blocks.LAVA)) continue;
                    // 确认脚下一格也是实心非水方块
                    if (world.getFluidState(topBlock).isEmpty() && world.getFluidState(new BlockPos(x, topY, z)).isEmpty()) {
                        return new BlockPos(x, topY, z);
                    }
                }
            }
        }
        return null;
    }
}
