package dev.geow.worldgen;

import dev.geow.world.GeoWorldContext;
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
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.Heightmap;
import net.minecraft.world.World;

/** 干燥陆地出生点保护（后台线程解析预筛 + 主线程仅单次区块校验）与维度切换生命周期钩子。 */
public final class GeoWorldGenHooks {
    private GeoWorldGenHooks() {}

    private static volatile boolean spawnLocked = false;
    private static volatile BlockPos safeLandSpawn = null;
    private static volatile boolean spawnSearchPending = false;
    private static final Set<UUID> welcomedPlayers = ConcurrentHashMap.newKeySet();
    public static volatile int spawnSearchRadius = 32000;

    public static void register() {
        ServerWorldEvents.LOAD.register((server, world) -> {
            if (world.getRegistryKey() == World.OVERWORLD) {
                spawnLocked = false; safeLandSpawn = null; spawnSearchPending = false;
                welcomedPlayers.clear();
            }
            var biomeReg = server.getRegistryManager().get(RegistryKeys.BIOME);
            if (biomeReg != null) GeoBiomeSource.bindGlobalRegistry(biomeReg);
        });

        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (spawnLocked || spawnSearchPending) return;
            ServerWorld ow = server.getOverworld();
            if (ow == null) return;
            int cx = ow.getLevelProperties().getSpawnX() >> 4, cz = ow.getLevelProperties().getSpawnZ() >> 4;
            if (ow.getChunkManager().getChunk(cx, cz, net.minecraft.world.chunk.ChunkStatus.FULL, false) == null) return;
            startAsyncSpawnSearch(server, ow);
        });

        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            ServerPlayerEntity sp = handler.player;
            if (!welcomedPlayers.add(sp.getUuid())) return;
            CompletableFuture.runAsync(() -> {
                try { Thread.sleep(1500L); } catch (InterruptedException ignored) {}
                server.execute(() -> {
                    if (!sp.isAlive() || sp.getEntityWorld() != server.getOverworld()) return;
                    BlockPos p = sp.getBlockPos();
                    BlockState below = server.getOverworld().getBlockState(p.down());
                    boolean inWater = server.getOverworld().getFluidState(p).isIn(FluidTags.WATER);
                    boolean onIce = below.isOf(Blocks.ICE) || below.isOf(Blocks.PACKED_ICE) || below.isOf(Blocks.FROSTED_ICE) || below.isOf(Blocks.BLUE_ICE);
                    if (!inWater && !onIce && sp.getY() >= 64.0) return;

                    BlockPos fallback = safeLandSpawn;
                    if (fallback != null) teleportSafely(server.getOverworld(), sp, fallback);
                    else {
                        long seed = server.getOverworld().getSeed();
                        int px = (int) sp.getX(), pz = (int) sp.getZ();
                        CompletableFuture.supplyAsync(() -> findAnalyticDryLand(seed, px, pz, spawnSearchRadius)).thenAccept(cand -> server.execute(() -> {
                            if (sp.isAlive() && cand != null) {
                                ServerWorld ow = server.getOverworld();
                                BlockPos real = verifyLoadedOrGenerate(ow, cand);
                                safeLandSpawn = real != null ? real : cand;
                                teleportSafely(ow, sp, safeLandSpawn);
                            }
                        }));
                    }
                });
            });
        });
    }

    private static void teleportSafely(ServerWorld ow, ServerPlayerEntity sp, BlockPos target) {
        ChunkPos cp = new ChunkPos(target.getX() >> 4, target.getZ() >> 4);
        ow.getChunkManager().getChunk(cp.x, cp.z, net.minecraft.world.chunk.ChunkStatus.FULL, true);
        BlockPos real = verifyRealChunkSurface(ow, target.getX(), target.getZ());
        BlockPos dest = real != null ? real : new BlockPos(target.getX(), Math.max(66, target.getY() + 1), target.getZ());
        sp.fallDistance = 0.0f;
        sp.requestTeleport(dest.getX() + 0.5, dest.getY() + 0.5, dest.getZ() + 0.5);
    }

    private static BlockPos verifyLoadedOrGenerate(ServerWorld ow, BlockPos target) {
        ChunkPos cp = new ChunkPos(target.getX() >> 4, target.getZ() >> 4);
        ow.getChunkManager().getChunk(cp.x, cp.z, net.minecraft.world.chunk.ChunkStatus.FULL, true);
        return verifyRealChunkSurface(ow, target.getX(), target.getZ());
    }

    private static void startAsyncSpawnSearch(MinecraftServer server, ServerWorld ow) {
        spawnSearchPending = true;
        int sx = ow.getLevelProperties().getSpawnX(), sz = ow.getLevelProperties().getSpawnZ();
        long seed = ow.getSeed();
        Thread worker = new Thread(() -> {
            BlockPos candidate = findAnalyticDryLand(seed, sx, sz, spawnSearchRadius);
            server.execute(() -> {
                BlockPos finalPos = candidate != null ? verifyLoadedOrGenerate(ow, candidate) : null;
                if (finalPos == null && candidate != null) {
                    finalPos = findLoadedDryLandNonBlocking(ow, candidate.getX(), candidate.getZ(), 512);
                }
                if (finalPos != null) {
                    safeLandSpawn = finalPos;
                    ow.setSpawnPos(finalPos, 0.0f);
                    spawnLocked = true;
                    dev.geow.GeographicWorld.LOGGER.info("[GeographicWorld] 干燥陆地出生点已锁定: {}，距原出生点 {} 格",
                            finalPos, (int) Math.hypot(finalPos.getX() - sx, finalPos.getZ() - sz));
                }
                spawnSearchPending = false;
            });
        }, "Geow-Spawn-Finder");
        worker.setDaemon(true);
        worker.start();
    }

    private static BlockPos findAnalyticDryLand(long seed, int originX, int originZ, int maxRadius) {
        var wp = GeoWorldContext.params();
        double maxY = 636, minY = -58, lf = wp.landFraction, st = wp.plateStrength;
        double bestScore = -1e9;
        BlockPos best = null;
        for (int r = 0; r <= maxRadius; r += 64) {
            for (int dx = -r; dx <= r; dx += 64) {
                for (int dz = -r; dz <= r; dz += 64) {
                    if (r > 0 && Math.abs(dx) != r && Math.abs(dz) != r) continue;
                    int x = originX + dx, z = originZ + dz;
                    double h = GeoHeightMath.surfaceHeight(x, z, seed, minY, maxY, lf, st);
                    if (h < 75 || h > 150) continue;
                    double h1 = GeoHeightMath.surfaceHeight(x + 48, z, seed, minY, maxY, lf, st);
                    double h2 = GeoHeightMath.surfaceHeight(x - 48, z, seed, minY, maxY, lf, st);
                    double h3 = GeoHeightMath.surfaceHeight(x, z + 48, seed, minY, maxY, lf, st);
                    double h4 = GeoHeightMath.surfaceHeight(x, z - 48, seed, minY, maxY, lf, st);
                    if (Math.min(Math.min(h1, h2), Math.min(h3, h4)) < 68) continue;
                    double score = -r * 0.01 - Math.abs(h - 95) * 0.05;
                    if (score > bestScore) { bestScore = score; best = new BlockPos(x, (int) h, z); }
                }
            }
            if (best != null && r > Math.max(512, Math.hypot(best.getX() - originX, best.getZ() - originZ) + 256)) break;
        }
        return best;
    }

    private static BlockPos findLoadedDryLandNonBlocking(ServerWorld ow, int cx, int cz, int radius) {
        for (int r = 0; r <= radius; r += 32) {
            for (int dx = -r; dx <= r; dx += 32) {
                for (int dz = -r; dz <= r; dz += 32) {
                    if (r > 0 && Math.abs(dx) != r && Math.abs(dz) != r) continue;
                    int x = cx + dx, z = cz + dz;
                    ChunkPos cp = new ChunkPos(x >> 4, z >> 4);
                    if (ow.getChunkManager().getChunk(cp.x, cp.z, net.minecraft.world.chunk.ChunkStatus.FULL, false) == null) continue;
                    BlockPos p = verifyRealChunkSurface(ow, x, z);
                    if (p != null) return p;
                }
            }
        }
        return null;
    }

    private static BlockPos verifyRealChunkSurface(ServerWorld world, int x, int z) {
        int topY = world.getTopY(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, x, z);
        if (topY <= 64 || topY >= 320) return null;
        BlockPos surface = new BlockPos(x, topY - 1, z);
        BlockState st = world.getBlockState(surface);
        if (st.isAir() || !st.getFluidState().isEmpty()) return null;
        if (world.getFluidState(surface.up()).isIn(FluidTags.WATER)) return null;
        if (st.isOf(Blocks.ICE) || st.isOf(Blocks.PACKED_ICE) || st.isOf(Blocks.BLUE_ICE)) return null;
        return new BlockPos(x, topY, z);
    }

    public static BlockPos currentSafeLandSpawn() { return safeLandSpawn; }
}
