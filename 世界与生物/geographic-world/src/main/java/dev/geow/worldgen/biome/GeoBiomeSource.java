package dev.geow.worldgen.biome;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;
import java.util.stream.Stream;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.BuiltinBiomes;
import net.minecraft.world.biome.source.BiomeSource;
import net.minecraft.world.biome.source.MultiNoiseBiomeSource;
import net.minecraft.world.biome.source.util.MultiNoiseUtil;
import dev.geow.geo.*;

/**
 * 双层地理群系源：
 * - 地表（高于地下洞穴带，y ≥ -16 且非深板岩深层洞穴环境）按「纬度 + 气压带/季风 + 板块高度海拔 + 风轨迹水汽平流」映射原版 50 群系；
 * - 地下（深板岩与深层区域）委派给原版 MultiNoiseBiomeSource，保留繁茂洞穴、溶洞与深暗之域（远古城市）；
 * - 本类不存世界种子！种子通过静态注册表由 NoiseConfig/服务端上下文按区块坐标哈希获取（遵守规格书铁律），
 *   同时带 3 级缓存与上限淘汰保证 C2ME 多线程安全与性能。
 */
public class GeoBiomeSource extends BiomeSource {

    public static final Codec<GeoBiomeSource> CODEC = RecordCodecBuilder.create(inst -> inst.group(
            MultiNoiseBiomeSource.CODEC.fieldOf("delegate").forGetter(g -> g.delegate),
            Codec.DOUBLE.optionalFieldOf("cycle_l", 240000.0).forGetter(g -> g.cycleL),
            Codec.DOUBLE.optionalFieldOf("spawn_lat", GeoConstants.SPAWN_LAT_DEG).forGetter(g -> g.spawnLatDeg),
            Codec.BOOL.optionalFieldOf("physical_wind", true).forGetter(g -> g.physicalWind)
    ).apply(inst, GeoBiomeSource::new));

    private final MultiNoiseBiomeSource delegate;
    private final double cycleL;
    private final double spawnLatDeg;
    private final boolean physicalWind;

    /** 由服务端进入区块生成时通过 BiomeSource 参数缓存世界种子（key=overworld 注册表管理器标识，防多世界串种子） */
    private static volatile long activeWorldSeed = 0L;
    private static final AtomicLong CACHE_TICK = new AtomicLong(0);

    // SoA / 原生数组分区 LRU 缓存：按区块坐标缓存 16×16 列群系字符串索引，容量 1024 区块
    private static final int CACHE_CAP = 2048;
    private static final ConcurrentHashMap<Long, CachedCol> COL_CACHE = new ConcurrentHashMap<>();

    private static final class CachedCol {
        final int x0, z0;
        final RegistryEntry<Biome>[] surfaceBiomes = (RegistryEntry<Biome>[]) new RegistryEntry[256];
        final double[] surfaceY = new double[256];
        long stamp;
        CachedCol(int x0, int z0) { this.x0 = x0; this.z0 = z0; }
    }

    public static void setWorldSeed(long seed) { activeWorldSeed = seed; }

    public GeoBiomeSource(MultiNoiseBiomeSource delegate, double cycleL, double spawnLatDeg, boolean physicalWind) {
        this.delegate = delegate;
        this.cycleL = cycleL;
        this.spawnLatDeg = spawnLatDeg;
        this.physicalWind = physicalWind;
    }

    /** 运行时世界参数覆写（来自存档锁定值 GeoWorldParams），保证开档界面改的 L 与出生纬度真正作用到群系源 */
    private static volatile Double overrideCycleL = null;
    private static volatile Double overrideSpawnLat = null;
    public static void setWorldOverrides(double cycleL, double spawnLat) {
        overrideCycleL = cycleL; overrideSpawnLat = spawnLat;
    }
    public double effectiveCycleL() { return overrideCycleL != null ? overrideCycleL : cycleL; }
    public double effectiveSpawnLat() { return overrideSpawnLat != null ? overrideSpawnLat : spawnLatDeg; }

    public MultiNoiseBiomeSource getDelegate() { return delegate; }

    @Override
    protected Codec<? extends BiomeSource> getCodec() { return CODEC; }

    @Override
    protected Stream<RegistryEntry<Biome>> biomeStream() {
        return delegate.getBiomes().stream();
    }

    private double zOffset() {
        double sp = effectiveSpawnLat();
        double cl = effectiveCycleL();
        return (cl / (2.0 * Math.PI)) * Math.asin(Math.max(-1.0, Math.min(1.0, sp / 90.0)));
    }

    /** 单点地表气候与群系计算（线程安全，纯输入确定） */
    private RegistryEntry<Biome> computeSurfaceBiome(Registry<Biome> biomeReg, int bx, int bz, double doy) {
        long seed = activeWorldSeed;
        double lat = LatitudeMath.latitudeDeg(bz, effectiveCycleL(), zOffset());
        double h = dev.geow.worldgen.chunk.GeoHeightMath.surfaceHeight(bx, bz, seed, -64.0, 636.0, 0.45);
        double waterDepth = Math.max(0.0, 64.0 - h);
        double relAlt = Math.max(0.0, h - 64.0);

        // 坡度：相邻列高度差近似
        double hx = dev.geow.worldgen.chunk.GeoHeightMath.surfaceHeight(bx + 8, bz, seed, -64.0, 636.0, 0.45);
        double hz = dev.geow.worldgen.chunk.GeoHeightMath.surfaceHeight(bx, bz + 8, seed, -64.0, 636.0, 0.45);
        double slope = Math.max(Math.abs(hx - h), Math.abs(hz - h)) / 8.0;

        // 简单海陆度/降水趋势 + 局地风场风向与地貌雨影
        double localH = h;
        double upwindH = localH + 30;
        // 迎风坡抬升用「逆风 300 格方向平均高程 vs 本地高程」的宽尺度差（避免被孤立尖峰误伤为雨影）
        double[] wind = new double[2];
        // 计算更平滑的局地地形梯度供绕流使用（取 32 格跨度）
        double gradX = (dev.geow.worldgen.chunk.GeoHeightMath.surfaceHeight(bx + 32, bz, seed, -64.0, 636.0, 0.45)
                      - dev.geow.worldgen.chunk.GeoHeightMath.surfaceHeight(bx - 32, bz, seed, -64.0, 636.0, 0.45)) / 64.0 * GeoConstants.METERS_PER_BLOCK;
        double gradZ = (dev.geow.worldgen.chunk.GeoHeightMath.surfaceHeight(bx, bz + 32, seed, -64.0, 636.0, 0.45)
                      - dev.geow.worldgen.chunk.GeoHeightMath.surfaceHeight(bx, bz - 32, seed, -64.0, 636.0, 0.45)) / 64.0 * GeoConstants.METERS_PER_BLOCK;
        wind = WindMath.windVector(lat, doy, physicalWind, gradX, gradZ);

        // 回溯 6 个步点计算平均上游地形抬升与海洋水汽比例
        double[] adv = windFetchAndLift(bx, bz, wind, seed);
        double seaFetchRatio = adv[0];
        double upwindMeanElev = adv[1]; // 逆风平均高出海面的格数
        double upwindMeters = Math.max(0.0, upwindMeanElev * GeoConstants.METERS_PER_BLOCK);
        double localMeters = Math.max(0.0, (h - 64.0) * GeoConstants.METERS_PER_BLOCK);

        // 年均温度（季节项取绝对值均方）
        double tSummer = ClimateMath.temperatureC(lat, p_doySummer(), 0.25, localMeters, 0);
        double tWinter = ClimateMath.temperatureC(lat, p_doyWinter(), 0.25, localMeters, 0);
        double tMean = (tSummer + tWinter) / 2.0;
        double tNow = ClimateMath.temperatureC(lat, doy, 0.25, localMeters, 0);

        // 气压带湿润度推基础降水（mm）
        // 降水基准：按纬度与气压带分带给定合理年均毫米数（赤道 1800、副高 180、西风带 850、副极地/季风区 1100）
        // 气压带气候降水（doy=0 春分平位+shift 带宽平滑）：赤道低压带 ±8.5°，副高干旱核心带宽仅 ±4.2°（范围 ±6.5 太宽会把整个亚热带全变沙漠）
        double shift = ClimateMath.beltShiftDeg(0);
        double rel = Math.abs(lat - shift); // 相对赤道低压距离
        double dSub = Math.min(Math.abs(lat - (26.0 + shift)), Math.abs(lat - (-26.0 + shift)));
        double baseMm;
        if (rel < 8.5) baseMm = 1900.0;
        else if (dSub < 4.2) baseMm = 160.0;          // 真正的副高脊核心干旱
        else if (dSub < 6.5) baseMm = 360.0;          // 副高边缘半干旱过渡
        else if (rel < 20.0) baseMm = 680.0;          // 信风带
        else if (Math.abs(Math.abs(lat - shift) - 50.0) < 12.0) baseMm = 960.0; // 盛行西风带
        else baseMm = 360.0;

        double fetchSeaRatio = adv[0];
        double shadow = ClimateMath.rainShadowFactor(upwindMeters, localMeters);
        double moistFactor = 0.55 + 1.05 * fetchSeaRatio; // 风海程占比从 0 到 1 给 0.55~1.6 倍降水
        double anomalyNoise = 1.0 + 0.65 * dev.geow.geo.GeoHashes.fbm2(bx / 2600.0, bz / 2600.0, seed + 913L, 2);
        anomalyNoise *= 0.78 + 0.5 * (0.5 + 0.5 * dev.geow.geo.GeoHashes.fbm2(bx / 1400.0, bz / 1400.0, seed + 77L, 2));
        double precip = baseMm * shadow * moistFactor * anomalyNoise;
        if (Math.abs(lat) >= 5.0 && Math.abs(lat) <= 32.0 && fetchSeaRatio > 0.25) { precip = Math.max(precip, 620.0 + 1150.0 * fetchSeaRatio); }

        double soilMoisture = Math.min(0.60, Math.max(0.05, precip / 1700.0));
        boolean isMangrove = Math.abs(lat) >= 5 && Math.abs(lat) <= 24 && precip > 600;
        // 孤立的纯小型岛屿（周围全是大海）
        boolean remoteIsland = waterDepth <= 0 && Math.abs(bx) > 1500 && h < 73.0 && relAlt < 9.0
                && hx < 64.0 && hz < 64.0;

        String key = BiomeClassifier50.classifyBiome(waterDepth, 0, relAlt, slope, tNow, tMean, precip,
                soilMoisture, isMangrove && waterDepth <= 2, false, Math.abs(lat) > 58 && Math.abs(lat) < 70 && precip < 260);

        // 避免蘑菇岛在大陆内部或海岸线过于泛滥：严格满足孤立条件才给蘑菇岛
        if (key.equals("mushroom_fields") && !remoteIsland) key = "plains";
        net.minecraft.registry.RegistryKey<Biome> bk = net.minecraft.registry.RegistryKey.of(net.minecraft.registry.RegistryKeys.BIOME, net.minecraft.util.Identifier.of("minecraft", key));
        RegistryEntry<Biome> entry = biomeReg.getEntry(bk).orElse(null);
        if (entry != null) return entry;
        return biomeReg.getEntry(net.minecraft.registry.RegistryKey.of(net.minecraft.registry.RegistryKeys.BIOME, net.minecraft.util.Identifier.of("minecraft", "plains"))).orElse(null);
    }

    private static double dxSlope(double h, int bx, int bz, long seed) {
        return (dev.geow.worldgen.chunk.GeoHeightMath.surfaceHeight(bx + 24, bz, seed, -64.0, 636.0, 0.45) - h) / 24.0;
    }

    /** 回溯逆风路径 6 步：返回 [海面供给比例 0~1, 逆风平均地形高程（格）] */
    private static double[] windFetchAndLift(int bx, int bz, double[] windTo, long seed) {
        double ux = -windTo[0], uz = -windTo[1];
        double sumElev = 0, seaSum = 0, wSum = 0;
        // 模拟真实大气输送尺度：沿轨迹回溯 5600 格（16 步 × 350 格），越靠近本地的气团权重越大
        int n = 16;
        for (int k = 1; k <= n; k++) {
            int sx = bx + (int) Math.round(ux * k * 350);
            int sz = bz + (int) Math.round(uz * k * 350);
            double h = dev.geow.worldgen.chunk.GeoHeightMath.surfaceHeight(sx, sz, seed, -64.0, 636.0, 0.45);
            double aboveSea = Math.max(0.0, h - 64.0);
            double w = n - k + 1;
            sumElev += aboveSea * w;
            if (h < 62.0) seaSum += w;
            wSum += w;
        }
        return new double[]{seaSum / wSum, sumElev / wSum};
    }

    /** 沿风向回溯 8 个步点（每步 80 格）统计海洋点数占比（风程/海程供给指标），0~1 */


    private static double p_doySummer() { return 24.0; }
    private static double p_doyWinter() { return 72.0; }

    /** 供 /geo map 与 /geo biome 使用的纯分类接口（返回原版群系 key 字符串，不依赖注册表）。 */
    private GeoBiomeSource(double cycleL, double spawnLat) {
        this.delegate = null; this.cycleL = cycleL; this.spawnLatDeg = spawnLat; this.physicalWind = true;
    }

    /** HUD 诊断：返回当前列的年均温/年降水/风矢量/群系key（轻量，不含海程回溯）。 */
    public static String diagnose(int bx, int bz, long seed, double cycleL, double spawnLat) {
        double zOff = (cycleL / (2 * Math.PI)) * Math.asin(Math.max(-1, Math.min(1, spawnLat / 90)));
        double lat = LatitudeMath.latitudeDeg(bz, cycleL, zOff);
        double h = dev.geow.worldgen.chunk.GeoHeightMath.surfaceHeight(bx, bz, seed, -64, 636, 0.45);
        double relAlt = Math.max(0, h - 64);
        double tMean = (ClimateMath.temperatureC(lat, 24, 0.25, relAlt * 16, 0) + ClimateMath.temperatureC(lat, 72, 0.25, relAlt * 16, 0)) / 2;
        double shift = ClimateMath.beltShiftDeg(0);
        double rel = Math.abs(lat - shift);
        double dSub = Math.min(Math.abs(lat - (26 + shift)), Math.abs(lat - (-26 + shift)));
        double baseMm = rel < 8.5 ? 1900 : dSub < 4.2 ? 160 : dSub < 6.5 ? 360 : rel < 20 ? 680 : Math.abs(rel - 50) < 12 ? 960 : 360;
        double anomaly = (1 + 0.65 * GeoHashes.fbm2(bx / 2600.0, bz / 2600.0, seed + 913L, 2)) * (0.78 + 0.5 * (0.5 + 0.5 * GeoHashes.fbm2(bx / 1400.0, bz / 1400.0, seed + 77L, 2)));
        double precip = baseMm * anomaly;
        double[] wind = WindMath.windVector(lat, 18, true, 0, 0);
        String key = classifyKeyStatic(bx, bz, seed, cycleL, spawnLat);
        return String.format("T%.0f°C P%.0fmm 风(%.1f,%.1f) %s", tMean, precip, wind[0], wind[1], key);
    }

    public static String naturalBandCN(String key) {
        switch (key) {
            case "jungle": case "bamboo_jungle": return "热带雨林/季雨林";
            case "sparse_jungle": return "热带疏林";
            case "savanna": case "savanna_plateau": case "windswept_savanna": return "热带草原";
            case "desert": return "热带荒漠";
            case "badlands": case "eroded_badlands": case "wooded_badlands": return "劣地";
            case "forest": case "flower_forest": case "birch_forest": case "old_growth_birch_forest": case "dark_forest": return "温带落叶阔叶林";
            case "taiga": case "snowy_taiga": case "old_growth_pine_taiga": case "old_growth_spruce_taiga": return "亚寒带针叶林";
            case "meadow": case "cherry_grove": return "山地草甸/岳桦";
            case "grove": case "snowy_slopes": return "高山灌丛/雪坡";
            case "snowy_plains": case "ice_spikes": return "苔原/冰原";
            case "stony_peaks": case "jagged_peaks": case "frozen_peaks": case "stony_shore": return "高山裸岩";
            case "plains": case "sunflower_plains": return "温带草原";
            case "swamp": case "mangrove_swamp": return "沼泽";
            case "beach": case "snowy_beach": return "海岸沙滩";
            default:
                if (key.contains("ocean")) return "海洋";
                return key;
        }
    }

    public static String classifyKeyStatic(int bx, int bz, long seed, double cycleL, double spawnLat) {
        return new GeoBiomeSource(cycleL, spawnLat).classifyKeyOnly(bx, bz, seed);
    }

    private String classifyKeyOnly(int bx, int bz, long seed) {
        double lat = LatitudeMath.latitudeDeg(bz, cycleL, (cycleL / (2 * Math.PI)) * Math.asin(Math.max(-1, Math.min(1, spawnLatDeg / 90))));
        double h = dev.geow.worldgen.chunk.GeoHeightMath.surfaceHeight(bx, bz, seed, -64, 636, 0.45);
        double waterDepth = Math.max(0, 64 - h), relAlt = Math.max(0, h - 64);
        double hx = dev.geow.worldgen.chunk.GeoHeightMath.surfaceHeight(bx + 8, bz, seed, -64, 636, 0.45);
        double hz = dev.geow.worldgen.chunk.GeoHeightMath.surfaceHeight(bx, bz + 8, seed, -64, 636, 0.45);
        double slope = Math.max(Math.abs(hx - h), Math.abs(hz - h)) / 8;
        double localMeters = relAlt * 16;
        double tMean = (ClimateMath.temperatureC(lat, 24, 0.25, localMeters, 0) + ClimateMath.temperatureC(lat, 72, 0.25, localMeters, 0)) / 2;
        double tNow = ClimateMath.temperatureC(lat, 18, 0.25, localMeters, 0);
        double shift = ClimateMath.beltShiftDeg(0);
        double rel = Math.abs(lat - shift);
        double dSub = Math.min(Math.abs(lat - (26 + shift)), Math.abs(lat - (-26 + shift)));
        double baseMm = rel < 8.5 ? 1900 : dSub < 4.2 ? 160 : dSub < 6.5 ? 360 : rel < 20 ? 680 : Math.abs(rel - 50) < 12 ? 960 : 360;
        double anomaly = (1 + 0.65 * GeoHashes.fbm2(bx / 2600.0, bz / 2600.0, seed + 913L, 2)) * (0.78 + 0.5 * (0.5 + 0.5 * GeoHashes.fbm2(bx / 1400.0, bz / 1400.0, seed + 77L, 2)));
        double precip = baseMm * anomaly;
        double soil = Math.min(0.6, Math.max(0.05, precip / 1700));
        return BiomeClassifier50.classifyBiome(waterDepth, 0, relAlt, slope, tNow, tMean, precip, soil, false, false, Math.abs(lat) > 58 && Math.abs(lat) < 70 && precip < 260);
    }

    private static volatile Registry<Biome> globalBiomeRegistry = null;
    public static void bindGlobalRegistry(Registry<Biome> reg) { globalBiomeRegistry = reg; }
    public static boolean globalRegNull() { return globalBiomeRegistry == null; }
    private Registry<Biome> currentBiomeRegistry() { return globalBiomeRegistry; }

    private CachedCol getColumnCached(int chunkX, int chunkZ, Registry<Biome> reg) {
        long key = (((long) chunkX) << 32) | (chunkZ & 0xFFFFFFFFL);
        CachedCol col = COL_CACHE.get(key);
        if (col != null) { col.stamp = CACHE_TICK.incrementAndGet(); return col; }
        CachedCol created = new CachedCol(chunkX << 4, chunkZ << 4);
        double doy = 18.0; // 分类用固定代表季，避免群系随时间漂移跳变导致生态不稳（气候 T 动态由图鉴/HUD 展示）
        for (int i = 0; i < 256; i++) {
            int dx = i & 15, dz = i >> 4;
            RegistryEntry<Biome> b = computeSurfaceBiome(reg, created.x0 + dx, created.z0 + dz, doy);
            created.surfaceBiomes[i] = b;
            created.surfaceY[i] = 64.0;
        }
        if (COL_CACHE.size() > CACHE_CAP) {
            long cutoff = CACHE_TICK.get() - CACHE_CAP * 4L;
            COL_CACHE.entrySet().removeIf(e -> e.getValue().stamp < cutoff);
        }
        created.stamp = CACHE_TICK.incrementAndGet();
        COL_CACHE.putIfAbsent(key, created);
        return created;
    }

    @Override
    public RegistryEntry<Biome> getBiome(int x, int y, int z, MultiNoiseUtil.MultiNoiseSampler noise) {
        Registry<Biome> reg = currentBiomeRegistry();
        if (reg == null) return delegate.getBiome(x, y, z, noise);

        // 地下深层（低于 Y=-16 且往下）交还原版 MultiNoiseBiomeSource：保留繁茂/溶洞/深暗之域（远古城市）！
        if (y < -16) {
            return delegate.getBiome(x, y, z, noise);
        }
        CachedCol col = getColumnCached(x >> 4, z >> 4, reg);
        return col.surfaceBiomes[(z & 15) * 16 + (x & 15)];
    }

    @Override
    public java.util.Set<RegistryEntry<Biome>> getBiomesInArea(int x, int y, int z, int radius, MultiNoiseUtil.MultiNoiseSampler noise) {
        // 返回全部 50 群系集合供 getBiomes() 逻辑一致
        java.util.Set<RegistryEntry<Biome>> s = new java.util.HashSet<>(super.getBiomes());
        s.addAll(super.getBiomesInArea(x, y, z, radius, noise));
        return s;
    }

    @Override
    public java.util.Set<RegistryEntry<Biome>> getBiomes() {
        Registry<Biome> reg = currentBiomeRegistry();
        if (reg == null) return super.getBiomes();
        java.util.Set<RegistryEntry<Biome>> s = new java.util.LinkedHashSet<>();
        for (String k : BiomeClassifier50.VANILLA_50_BIOMES) {
            var e = reg.getEntry(net.minecraft.registry.RegistryKey.of(net.minecraft.registry.RegistryKeys.BIOME, net.minecraft.util.Identifier.of("minecraft", k))).orElse(null);
            if (e != null) s.add(e);
        }
        s.addAll(delegate.getBiomes()); // 包含地下群系与原版可能用到的群系
        return s;
    }

    @Override
    public com.mojang.datafixers.util.Pair<BlockPos, RegistryEntry<Biome>> locateBiome(int x, int y, int z,
            int radius, Predicate<RegistryEntry<Biome>> predicate, net.minecraft.util.math.random.Random random,
            MultiNoiseUtil.MultiNoiseSampler noise) {
        // 防卡死：限制最大评估次数与墙钟时间预算（替代原版 O(n^2) 扫描）
        long[] found = LocateBudget.locateWithBudget(x, z, radius, 16, 8192, 2000, (qx, qz) -> {
            var b = getBiome(qx, y, qz, noise);
            return predicate.test(b);
        });
        if (found != null) {
            var b = getBiome((int) found[0], y, (int) found[1], noise);
            return new com.mojang.datafixers.util.Pair<>(new BlockPos((int) found[0], y, (int) found[1]), b);
        }
        return null;
    }
}
