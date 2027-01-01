package dev.geow.world;

import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.world.World;
import dev.geow.worldgen.chunk.GeoChunkGenerator;

/**
 * 世界生成参数与种子的「单一真源」注册表：
 * - 按维度 key 存主世界种子与锁定参数，杜绝全局单值被下界/末地 LOAD 覆盖；
 * - 生成路径一律读存档锁定的参数（plateStrength、landFraction、cycleL、spawnLatDeg 等），绝不读客户端 GeoConfig；
 * - 高度上下限统一由本类给出（minY = -58, maxY = 维度顶 - 4），禁止 306/310 散落硬编码。
 */
public final class GeoWorldContext {
    private GeoWorldContext() {}

    private static final ConcurrentHashMap<String, Long> SEEDS_BY_DIM = new ConcurrentHashMap<>();
    private static volatile long overworldSeed = Long.MIN_VALUE; // 用 Long.MIN_VALUE 哨兵区分「未绑定」与「真实种子=0」
    private static volatile GeoWorldParams lockedParams = null;
    private static volatile String activeDimensionKey = "minecraft:overworld";

    private static long seedOf(net.minecraft.world.World w) {
        if (w instanceof net.minecraft.server.world.ServerWorld sw) return sw.getSeed();
        return overworldSeed != Long.MIN_VALUE ? overworldSeed : 0L;
    }

    public static void bindWorld(World world, GeoWorldParams p) {
        if (world == null) return;
        String key = world.getRegistryKey().getValue().toString();
        SEEDS_BY_DIM.put(key, seedOf(world));
        if (world.getRegistryKey() == World.OVERWORLD) {
            overworldSeed = seedOf(world);
            activeDimensionKey = key;
            if (p != null) lockedParams = p;
        } else if (world.getDimension().hasCeiling() == false && world.getDimension().hasSkyLight() && overworldSeed == Long.MIN_VALUE) {
            // 自定义主世界维度兜底：如果还没绑定主世界种子，可用同 generator 的种子补齐
        }
    }

    public static void bindServerOverworld(ServerWorld ow, GeoWorldParams p) {
        if (ow == null) {
            if (p != null) lockedParams = p;
            return;
        }
        bindWorld(ow, p);
        SEEDS_BY_DIM.put(World.NETHER.getValue().toString(), ow.getSeed());
        SEEDS_BY_DIM.put(World.END.getValue().toString(), ow.getSeed());
    }

    public static long seed() { return overworldSeed; } // 真实 0 种子合法返回 0，未绑定返回 Long.MIN_VALUE

    public static boolean seedBound() { return overworldSeed != Long.MIN_VALUE; }

    public static void updateSyncedSeed(long seed, GeoWorldParams p) {
        if (p != null) lockedParams = p;
        if (overworldSeed == Long.MIN_VALUE) overworldSeed = seed; // 客户端多人下用服务端同步种子
    }

    public static long seedForDimension(World w) {
        if (w == null) return overworldSeed != Long.MIN_VALUE ? overworldSeed : 0L;
        Long v = SEEDS_BY_DIM.get(w.getRegistryKey().getValue().toString());
        return v != null ? v : (overworldSeed != Long.MIN_VALUE ? overworldSeed : seedOf(w));
    }

    public static GeoWorldParams params() {
        if (lockedParams != null) return lockedParams;
        // 客户端多人等未显式绑定服务端锁定时，若已收到同步包则读同步缓存
        try {
            // 反射读取客户端同步缓存，避免纯 Java 数学层静态依赖 MC/客户端类
            Class<?> cls = Class.forName("dev.geow.client.GeoClientState");
            Object synced = cls.getMethod("getActiveOrNull").invoke(null);
            if (synced instanceof GeoWorldParams gp) return gp;
        } catch (Throwable ignored) {}
        return GeoWorldParams.createDefault();
    }

    public static double minYParam() { return -58.0; }
    public static int maxYParam() { return 636; }

    public static int maxYForHeightLimit(net.minecraft.world.HeightLimitView view) {
        return view.getTopY() - 4;
    }

    public static boolean isGeoWorld(World w) {
        try {
            if (w == null || w.getRegistryKey() != World.OVERWORLD) return false;
            if (w instanceof ServerWorld sw) {
                return sw.getChunkManager().getChunkGenerator() instanceof GeoChunkGenerator;
            }
            Object mc = Class.forName("net.minecraft.client.MinecraftClient").getMethod("getInstance").invoke(null);
            if (mc != null) {
                Object srv = mc.getClass().getMethod("getServer").invoke(mc);
                if (srv != null) {
                    Object ow = srv.getClass().getMethod("getOverworld").invoke(srv);
                    if (ow instanceof ServerWorld sw) return sw.getChunkManager().getChunkGenerator() instanceof GeoChunkGenerator;
                }
            }
            if (lockedParams != null) return true;
            try { return (boolean) Class.forName("dev.geow.client.GeoClientState").getMethod("isGeoGeneratorConfirmed").invoke(null); }
            catch (Throwable t) { return false; }
        } catch (Throwable t) {
            return false;
        }
    }
}
