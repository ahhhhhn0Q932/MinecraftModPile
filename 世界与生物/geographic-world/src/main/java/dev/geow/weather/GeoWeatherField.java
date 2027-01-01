package dev.geow.weather;

import dev.geow.GeoConfig;
import dev.geow.geo.GeoWeatherMath;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.World;
import dev.geow.world.GeoWorldContext;

/** 运行时地理天气桥（缓存 key 无碰撞：精确 ChunkPos.toLong 与 bucket 分字段判断）。 */
public final class GeoWeatherField {
    private GeoWeatherField() {}

    private record Key(long chunkLong, long bucket, int cellX, int cellZ) {}
    private static final ConcurrentHashMap<Key, GeoWeatherMath.WeatherState> CACHE = new ConcurrentHashMap<>();

    public static boolean enabled() { return GeoConfig.get().geoWeatherEnabled; }

    public static boolean isGeoWeather(World world) {
        return GeoWorldContext.isGeoWorld(world);
    }

    public static GeoWeatherMath.WeatherState at(World world, BlockPos pos) {
        long tod = world.getTimeOfDay();
        long bucket = tod / 100L; // 每 5 秒刷新
        long chunkLong = ChunkPos.toLong(pos.getX() >> 4, pos.getZ() >> 4);
        int cx = pos.getX() >> 5, cz = pos.getZ() >> 5;
        Key key = new Key(chunkLong, bucket, cx, cz);
        var v = CACHE.get(key);
        if (v != null) return v;

        long seed = GeoWorldContext.seed();
        if (seed == Long.MIN_VALUE) seed = GeoWorldContext.seedForDimension(world);
        var p = GeoWorldContext.params();
        var st = GeoWeatherMath.evaluate(tod, pos.getX(), pos.getZ(), seed, p.cycleL, p.spawnLatDeg,
                p.yearDays, p.obliquityDeg, world.isRaining(), world.isThundering());
        if (CACHE.size() > 32768) CACHE.clear();
        CACHE.put(key, st);
        return st;
    }

    /** 为没有 World 引用的 Biome 方法解析当前世界：专服直接用主世界，客户端通过反射取当前世界（避免专服加载客户端类崩溃）。 */
    public static World resolveWorld() {
        try {
            Class<?> mcCls = Class.forName("net.minecraft.client.MinecraftClient");
            Object mc = mcCls.getMethod("getInstance").invoke(null);
            if (mc != null) {
                Object world = mcCls.getField("world").get(mc);
                if (world instanceof World w) return w;
            }
        } catch (Throwable ignored) {}
        return cachedServer != null ? cachedServer.getOverworld() : null;
    }

    private static volatile net.minecraft.server.MinecraftServer cachedServer = null;
    public static void bindServer(net.minecraft.server.MinecraftServer s) { cachedServer = s; }
}
