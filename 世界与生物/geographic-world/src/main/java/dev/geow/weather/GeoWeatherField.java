package dev.geow.weather;

import dev.geow.GeoConfig;
import dev.geow.geo.GeoWeatherMath;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.MinecraftClient;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * 运行时地理天气查询桥：服务端与客户端各自按共享公式计算，结果一致无需额外封包。
 * 缓存粒度 32×32 格 + 200 tick 时间桶，避免每帧粒子循环反复计算正弦与哈希。
 */
public final class GeoWeatherField {
    private GeoWeatherField() {}

    private static final ConcurrentHashMap<Long, CacheEntry> CACHE = new ConcurrentHashMap<>();
    private record CacheEntry(long stamp, GeoWeatherMath.WeatherState state) {}

    public static boolean enabled() { return GeoConfig.get().geoWeatherEnabled; }

    public static boolean isGeoWeather(World world) {
        if (world == null || !enabled() || world.getRegistryKey() != World.OVERWORLD) return false;
        try {
            if (world instanceof ServerWorld sw) {
                return sw.getChunkManager().getChunkGenerator() instanceof dev.geow.worldgen.chunk.GeoChunkGenerator;
            }
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc.getServer() != null && mc.getServer().getOverworld() != null) {
                return mc.getServer().getOverworld().getChunkManager().getChunkGenerator() instanceof dev.geow.worldgen.chunk.GeoChunkGenerator;
            }
            return dev.geow.client.GeoClientState.getActiveOrNull() != null;
        } catch (Throwable t) {
            return false;
        }
    }

    public static GeoWeatherMath.WeatherState at(World world, BlockPos pos) {
        long tod = world.getTimeOfDay();
        long bucket = tod / 100L; // 每 5 秒刷新缓存桶
        long key = ((long) (pos.getX() >> 5) << 40) ^ ((long) (pos.getZ() >> 5) & 0xFFFFFFFL) ^ (bucket * 0x9E3779B97F4A7C15L);
        CacheEntry e = CACHE.get(key);
        if (e != null && e.stamp == bucket) return e.state;
        long seed = dev.geow.worldgen.GeoSeedHolder.getSeed();
        double cl = 240000, sp = 40, yd = 96, obl = 23.44;
        try {
            if (world instanceof ServerWorld sw) {
                var p = dev.geow.world.GeoWorldState.get(sw);
                seed = sw.getSeed(); cl = p.cycleL; sp = p.spawnLatDeg; yd = p.yearDays; obl = p.obliquityDeg;
            } else {
                var p = dev.geow.client.GeoClientState.get();
                if (seed == 0L && MinecraftClient.getInstance().getServer() != null && MinecraftClient.getInstance().getServer().getOverworld() != null) {
                    seed = MinecraftClient.getInstance().getServer().getOverworld().getSeed();
                }
                cl = p.cycleL; sp = p.spawnLatDeg; yd = p.yearDays; obl = p.obliquityDeg;
            }
        } catch (Throwable ignored) {}
        var st = GeoWeatherMath.evaluate(tod, pos.getX(), pos.getZ(), seed, cl, sp, yd, obl, world.isRaining(), world.isThundering());
        if (CACHE.size() > 16384) CACHE.clear();
        CACHE.put(key, new CacheEntry(bucket, st));
        return st;
    }

    /** 为没有 World 引用的 Biome 方法解析当前世界（优先客户端当前世界，其次服务端主世界）。 */
    public static World resolveWorld() {
        try {
            if (net.fabricmc.loader.api.FabricLoader.getInstance().getEnvironmentType() == net.fabricmc.api.EnvType.CLIENT) {
                MinecraftClient mc = MinecraftClient.getInstance();
                if (mc != null && mc.world != null) return mc.world;
            }
        } catch (Throwable ignored) {}
        try {
            var srv = net.fabricmc.loader.api.FabricLoader.getInstance();
            Class<?> regCls = Class.forName("net.fabricmc.fabric.impl.event.lifecycle.ServerLifecycleHooksImpl");
        } catch (Throwable ignored) {}
        // 反射 Fabric ServerLifecycleEvents 无静态 getter，用已缓存的 server 实例由主入口注入
        return cachedServer != null ? cachedServer.getOverworld() : null;
    }

    private static volatile net.minecraft.server.MinecraftServer cachedServer = null;
    public static void bindServer(net.minecraft.server.MinecraftServer s) { cachedServer = s; }
}
