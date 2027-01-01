package dev.geow.worldgen;

import dev.geow.worldgen.biome.GeoBiomeSource;
import dev.geow.worldgen.chunk.GeoHeightMath;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerWorldEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.Heightmap;

/**
 * 世界种子/群系注册表绑定 + 强化干燥陆地出生点系统：
 * 1) 用解析高度表做快速预筛（O(1) 不加载区块），找到候选陆地后再请求该区块真实生成并二次校验高度图；
 * 2) 搜索半径默认扩大到 32000 格（16 区块尺度以内精度搜索 + 大范围螺旋外扩），不再出现海里出生；
 * 3) 新玩家首次进服或位置在水中/冰面上方低于海岸安全线时，自动传送到锁定好的干燥陆地出生点。
 */
public final class GeoWorldGenHooks {
    private GeoWorldGenHooks() {}

    private static volatile boolean spawnLocked = false;
    private static volatile BlockPos safeLandSpawn = null;
    private static final Set<UUID> welcomedPlayers = ConcurrentHashMap.newKeySet();

    /** 配置：最大搜索半径（格），默认 32000，可通过 /geo 覆盖 */
    public static volatile int spawnSearchRadius = 32000;

    public static void register() {
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            var ow = server.getOverworld();
            if (ow != null) {
                var wp = dev.geow.world.GeoWorldState.get(ow);
                GeoBiomeSource.setWorldOverrides(wp.cycleL, wp.spawnLatDeg);
            }
        });
        ServerWorldEvents.LOAD.register((server, world) -> {
            if (world.getRegistryKey().equals(net.minecraft.world.World.OVERWORLD)) {
                spawnLocked = false;
                safeLandSpawn = null;
                welcomedPlayers.clear();
            }
            long seed = world.getSeed();
            GeoSeedHolder.setSeed(seed);
            GeoBiomeSource.setWorldSeed(seed);
            var biomeReg = server.getRegistryManager().get(RegistryKeys.BIOME);
            if (biomeReg != null) GeoBiomeSource.bindGlobalRegistry(biomeReg);
        });

        // 后台异步预搜索干燥陆地（避免主线程寻路卡 1 秒）
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (spawnLocked || spawnSearchPending) return;
            ServerWorld ow = server.getOverworld();
            if (ow == null) return;
            // 等待初始出生点周围的区块已就绪，保证 Heightmap 有真实数据可用
            int cx = ow.getLevelProperties().getSpawnX() >> 4, cz = ow.getLevelProperties().getSpawnZ() >> 4;
            if (ow.getChunkManager().getChunk(cx, cz, net.minecraft.world.chunk.ChunkStatus.FULL, false) == null) return;
            startAsyncSpawnSearch(server, ow);
        });

        // 进服检查（在 JOIN 后延迟 20 tick 再执行一次兜底，确保玩家位置已被原版 spawn 逻辑处理完毕）
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            ServerPlayerEntity sp = handler.player;
            if (!welcomedPlayers.add(sp.getUuid())) return;
            CompletableFuture.runAsync(() -> {
                try { Thread.sleep(1500L); } catch (InterruptedException ignored) {}
                server.execute(() -> {
                    if (!sp.isAlive() || sp.getEntityWorld() != server.getOverworld()) return;
                    ensurePlayerOnDryLand(server.getOverworld(), sp, true);
                });
            });
        });
    }

    private static volatile boolean spawnSearchPending = false;

    private static void startAsyncSpawnSearch(net.minecraft.server.MinecraftServer server, ServerWorld ow) {
        spawnSearchPending = true;
        int sx = ow.getLevelProperties().getSpawnX(), sz = ow.getLevelProperties().getSpawnZ();
        long seed = GeoSeedHolder.getSeed() != 0L ? GeoSeedHolder.getSeed() : ow.getSeed();
        Thread worker = new Thread(() -> {
            // 第一遍：纯解析高度表快速找「远离海岸、海拔 74~135、周围 3×3 采样也全是陆地」的候选点（范围 32,000 格）
            BlockPos candidate = findAnalyticDryLand(seed, sx, sz, spawnSearchRadius);
            dev.geow.GeographicWorld.LOGGER.info("[GeographicWorld] 解析高度预搜索干燥陆地结果: {}，提交区块生成校验...", candidate);
            final BlockPos targetToLoad = candidate;
            ow.getServer().execute(() -> {
                BlockPos finalPos = null;
                if (targetToLoad != null) {
                    // 强制生成目标区块（requestChunkBlocking 会同步生成，单次很快）
                    ChunkPos cp = new ChunkPos(targetToLoad.getX() >> 4, targetToLoad.getZ() >> 4);
                    var chunk = ow.getChunkManager().getChunk(cp.x, cp.z, net.minecraft.world.chunk.ChunkStatus.FULL, true);
                    if (chunk != null) {
                        finalPos = verifyRealChunkSurface(ow, targetToLoad.getX(), targetToLoad.getZ());
                    }
                }
                // 若解析预筛点校验仍不通过（极端海岸），在主线程带预算内兜底扫周围
                if (finalPos == null) {
                    finalPos = findRealChunkDryLandBounded(ow, sx, sz, 16000);
                }
                if (finalPos != null) {
                    safeLandSpawn = finalPos;
                    ow.setSpawnPos(finalPos, 0.0f);
                    spawnLocked = true;
                    dev.geow.GeographicWorld.LOGGER.info("[GeographicWorld] 干燥陆地出生点已最终锁定: ({}, {}, {})，距原出生点 {} 格",
                            finalPos.getX(), finalPos.getY(), finalPos.getZ(),
                            (int) Math.hypot(finalPos.getX() - sx, finalPos.getZ() - sz));
                } else {
                    // 超大面积纯海失败则允许下次 tick 再尝试
                    spawnSearchPending = false;
                    dev.geow.GeographicWorld.LOGGER.warn("[GeographicWorld] 暂未找到干燥陆地，将在下一轮继续扩大搜索");
                }
            });
        }, "Geow-Spawn-Finder");
        worker.setDaemon(true);
        worker.start();
    }


    /** 解析高度预筛：返回高质量内陆候选点（或最接近的陆地） */
    private static BlockPos findAnalyticDryLand(long seed, int originX, int originZ, int maxRadius) {
        double bestScore = -1e9;
        BlockPos best = null;
        // 螺旋环搜索，每步 64 格；先按 64 格步长扫，找到内陆候选再密集微调
        for (int r = 0; r <= maxRadius; r += 64) {
            int step = r == 0 ? 64 : 64;
            for (int dx = -r; dx <= r; dx += step) {
                for (int dz = -r; dz <= r; dz += step) {
                    if (r > 0 && Math.abs(dx) != r && Math.abs(dz) != r) continue;
                    int x = originX + dx, z = originZ + dz;
                    double h = GeoHeightMath.surfaceHeight(x, z, seed, -64, 310, 0.45);
                    if (h < 75 || h > 150) continue;
                    // 周围上下左右 48 格也都高于 68（确保不是狭窄沙嘴而是整块陆地）
                    double h1 = GeoHeightMath.surfaceHeight(x + 48, z, seed, -64, 310, 0.45);
                    double h2 = GeoHeightMath.surfaceHeight(x - 48, z, seed, -64, 310, 0.45);
                    double h3 = GeoHeightMath.surfaceHeight(x, z + 48, seed, -64, 310, 0.45);
                    double h4 = GeoHeightMath.surfaceHeight(x, z - 48, seed, -64, 310, 0.45);
                    if (Math.min(Math.min(h1, h2), Math.min(h3, h4)) < 68) continue;
                    // 评分：离原点越近分越高、高度适中（90 格）加分
                    double score = -r * 0.01 - Math.abs(h - 95) * 0.05;
                    if (score > bestScore) { bestScore = score; best = new BlockPos(x, (int) h, z); }
                }
            }
            // 一旦在半径 1500 以内找到满意候选，再在周边±256 精细网格里挑最佳点然后返回
            if (best != null && r > Math.max(512, Math.hypot(best.getX() - originX, best.getZ() - originZ) + 256)) {
                return refineAnalytic(best, seed, originX, originZ);
            }
        }
        return best != null ? refineAnalytic(best, seed, originX, originZ) : null;
    }

    private static BlockPos refineAnalytic(BlockPos around, long seed, int originX, int originZ) {
        BlockPos best = around;
        double bestScore = -1e9;
        for (int dx = -128; dx <= 128; dx += 8) {
            for (int dz = -128; dz <= 128; dz += 8) {
                int x = around.getX() + dx, z = around.getZ() + dz;
                double h = GeoHeightMath.surfaceHeight(x, z, seed, -64, 310, 0.45);
                if (h < 76 || h > 135) continue;
                double score = -Math.hypot(x - originX, z - originZ) * 0.01 - Math.abs(h - 90) * 0.08;
                if (score > bestScore) { bestScore = score; best = new BlockPos(x, (int) h, z); }
            }
        }
        return best;
    }

    /** 在已生成/可生成的真实区块里验证某列是否真正为陆地地表 */
    private static BlockPos verifyRealChunkSurface(ServerWorld world, int x, int z) {
        int topY = world.getTopY(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, x, z);
        if (topY <= 64 || topY >= 230) return null;
        BlockPos surface = new BlockPos(x, topY - 1, z);
        BlockState st = world.getBlockState(surface);
        if (st.isAir() || !st.getFluidState().isEmpty()) return null;
        if (world.getFluidState(surface.up()).isIn(FluidTags.WATER)) return null;
        // 防止落在冰面（冰封海面冻成了冰块）——冰面视为水！
        if (st.isOf(Blocks.ICE) || st.isOf(Blocks.PACKED_ICE) || st.isOf(Blocks.BLUE_ICE)) return null;
        return new BlockPos(x, topY, z);
    }

    private static BlockPos findRealChunkDryLandBounded(ServerWorld world, int cx, int cz, int radius) {
        for (int r = 0; r <= radius; r += 48) {
            for (int dx = -r; dx <= r; dx += 48) {
                for (int dz = -r; dz <= r; dz += 48) {
                    if (r > 0 && Math.abs(dx) != r && Math.abs(dz) != r) continue;
                    int x = cx + dx, z = cz + dz;
                    ChunkPos cp = new ChunkPos(x >> 4, z >> 4);
                    var ch = world.getChunkManager().getChunk(cp.x, cp.z, net.minecraft.world.chunk.ChunkStatus.FULL, false);
                    if (ch == null) continue; // 主线程兜底不强行同步生成太多区块防卡顿
                    BlockPos p = verifyRealChunkSurface(world, x, z);
                    if (p != null) return p;
                }
            }
        }
        return null;
    }

    private static void ensurePlayerOnDryLand(ServerWorld ow, ServerPlayerEntity sp, boolean forceIfInWater) {
        BlockPos p = sp.getBlockPos();
        // 检查玩家脚下方块（含 ICE 冰面）及头部流体
        BlockPos feet = p;
        BlockState below = ow.getBlockState(feet.down());
        boolean inWater = ow.getFluidState(feet).isIn(FluidTags.WATER) || ow.getFluidState(p).isIn(FluidTags.WATER);
        boolean onIce = below.isOf(Blocks.ICE) || below.isOf(Blocks.PACKED_ICE) || below.isOf(Blocks.FROSTED_ICE) || below.isOf(Blocks.BLUE_ICE);
        boolean belowSea = sp.getY() < 64.0;

        if (forceIfInWater && (inWater || onIce || belowSea)) {
            BlockPos target = safeLandSpawn;
            if (target == null || isInvalidTarget(world(ow), target)) {
                target = findAnalyticDryLand(ow.getSeed(), (int) sp.getX(), (int) sp.getZ(), spawnSearchRadius);
            }
            if (target != null) {
                // 确认目标区块加载并校验真实高度
                ChunkPos cp = new ChunkPos(target.getX() >> 4, target.getZ() >> 4);
                ow.getChunkManager().getChunk(cp.x, cp.z, net.minecraft.world.chunk.ChunkStatus.FULL, true);
                BlockPos real = verifyRealChunkSurface(ow, target.getX(), target.getZ());
                if (real == null) real = findRealChunkDryLandBounded(ow, target.getX(), target.getZ(), 3000);
                if (real != null) target = real;
                sp.fallDistance = 0.0f;
                sp.requestTeleport(target.getX() + 0.5, target.getY() + 1.0, target.getZ() + 0.5);
                safeLandSpawn = target;
                dev.geow.GeographicWorld.LOGGER.info("[GeographicWorld] 检测到玩家生于水/冰面，已安全传送至 ({}, {}, {})", target.getX(), target.getY(), target.getZ());
            }
        }
    }

    private static ServerWorld world(ServerWorld ow) { return ow; }

    private static boolean isInvalidTarget(ServerWorld ow, BlockPos target) {
        return target.getY() < 65;
    }

    public static BlockPos currentSafeLandSpawn() { return safeLandSpawn; }
}
