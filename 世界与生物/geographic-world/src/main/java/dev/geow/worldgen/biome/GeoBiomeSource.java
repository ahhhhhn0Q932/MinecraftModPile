package dev.geow.worldgen.biome;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;
import java.util.stream.Stream;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.source.BiomeSource;
import net.minecraft.world.biome.source.BiomeCoords;
import net.minecraft.world.biome.source.MultiNoiseBiomeSource;
import net.minecraft.world.biome.source.util.MultiNoiseUtil;
import dev.geow.geo.BiomeClassifier50;
import dev.geow.worldgen.climate.GeographyField;
import dev.geow.worldgen.GeoSeedHolder;

/**
 * 双层地理群系源（Step 4 正式版 0.4.0）：
 * - **坐标契约**：`getBiome(qx, qy, qz, noise)` 接收的是 **quart 坐标（方块坐标 ÷ 4）**！
 *   本实现统一先 `BiomeCoords.toBlock()` 转换为方块坐标再查列缓存与气候场，杜绝「群系纬度缩小 4 倍」；
 * - 地表（quart 方块高度 ≥ -16）由 `GeographyField` 全量气候场（纬度/气压带移动/季风雨型/风轨迹水汽/雨影/海拔递减）映射原版 50 群系；
 * - 地下深层委派原版 MultiNoiseBiomeSource 保留溶洞/繁茂/深暗之域；
 * - 列缓存为 int[256] SoA 索引数组 LRU（key=区块坐标+参数哈希，线程安全兼容 C2ME）；本类不存种子字段，种子从 GeoSeedHolder 读取。
 */
public class GeoBiomeSource extends BiomeSource {
    public static final Codec<GeoBiomeSource> CODEC = RecordCodecBuilder.create(inst -> inst.group(
            MultiNoiseBiomeSource.CODEC.fieldOf("delegate").forGetter(g -> g.delegate),
            Codec.DOUBLE.optionalFieldOf("cycle_l", 240000.0).forGetter(g -> g.cycleL),
            Codec.DOUBLE.optionalFieldOf("spawn_lat", 40.0).forGetter(g -> g.spawnLatDeg),
            Codec.BOOL.optionalFieldOf("physical_wind", true).forGetter(g -> g.physicalWind)
    ).apply(inst, GeoBiomeSource::new));

    private final MultiNoiseBiomeSource delegate;
    private final double cycleL;
    private final double spawnLatDeg;
    private final boolean physicalWind;

    private static volatile Registry<Biome> globalBiomeRegistry = null;
    private static volatile Double overrideCycleL = null, overrideSpawnLat = null;
    private static final AtomicLong STAMP = new AtomicLong(1);

    private static final int CACHE_CAP = 2048;
    private static final ConcurrentHashMap<Long, CachedCol> COL_CACHE = new ConcurrentHashMap<>();

    private static final String[] INDEX_TO_KEY = BiomeClassifier50.VANILLA_50_BIOMES;

    private static final class CachedCol {
        final long stampKey;
        final int[] biomeIds = new int[16]; // 4×4 个 quart 列（原版群系本来就是 4 格粒度！） // -1=delegate（深海/未注册时回退），0..49=50群系索引
        long stamp;
        CachedCol(long key) { this.stampKey = key; }
    }

    public GeoBiomeSource(MultiNoiseBiomeSource delegate, double cycleL, double spawnLatDeg, boolean physicalWind) {
        this.delegate = delegate; this.cycleL = cycleL; this.spawnLatDeg = spawnLatDeg; this.physicalWind = physicalWind;
    }

    private GeoBiomeSource(double cycleL, double spawnLatDeg) {
        this.delegate = null; this.cycleL = cycleL; this.spawnLatDeg = spawnLatDeg; this.physicalWind = true;
    }

    public MultiNoiseBiomeSource getDelegate() { return delegate; }
    public static void setWorldSeed(long seed) { GeoSeedHolder.setSeedRaw(seed); COL_CACHE.clear(); }
    public static void bindGlobalRegistry(Registry<Biome> reg) { globalBiomeRegistry = reg; COL_CACHE.clear(); }
    public static boolean globalRegNull() { return globalBiomeRegistry == null; }
    public static void setWorldOverrides(double cycleL, double spawnLat) {
        overrideCycleL = cycleL; overrideSpawnLat = spawnLat; COL_CACHE.clear();
    }
    public double effectiveCycleL() { return overrideCycleL != null ? overrideCycleL : cycleL; }
    public double effectiveSpawnLat() { return overrideSpawnLat != null ? overrideSpawnLat : spawnLatDeg; }
    public static void clearCache() { COL_CACHE.clear(); }

    @Override
    protected Codec<? extends BiomeSource> getCodec() { return CODEC; }

    @Override
    protected Stream<RegistryEntry<Biome>> biomeStream() { return delegate.getBiomes().stream(); }

    private static long paramHash(double cl, double sl) { return Double.hashCode(cl) * 31L + Double.hashCode(sl); }

    private CachedCol columnFor(int chunkX, int chunkZ) {
        double cl = effectiveCycleL(), sl = effectiveSpawnLat();
        long key = (((long) chunkX) * 341873128712L) ^ (((long) chunkZ) * 132897987541L) ^ (paramHash(cl, sl) << 24);
        CachedCol c = COL_CACHE.get(key);
        if (c != null) { c.stamp = STAMP.incrementAndGet(); return c; }

        long seed = dev.geow.world.GeoWorldContext.seed();
        if (seed == Long.MIN_VALUE) seed = GeoSeedHolder.getSeed();
        double yearDays = dev.geow.world.GeoWorldContext.params().yearDays;
        double obliq = dev.geow.world.GeoWorldContext.params().obliquityDeg;
        CachedCol fresh = new CachedCol(key);
        // 列群系以春夏季代表季（doy=18）做稳定分类，避免季节切换导致区块群系跳变；雨型用全年春秋均值已内置
        double doy = 18.0;
        for (int i = 0; i < 16; i++) {
            int bx = (chunkX << 4) + ((i & 3) << 2), bz = (chunkZ << 4) + ((i >> 2) << 2);
            String k = GeographyField.sample(bx, bz, seed, cl, sl, yearDays, obliq, doy).biomeKey();
            fresh.biomeIds[i] = indexOfKey(k);
        }
        if (COL_CACHE.size() > CACHE_CAP) {
            long cutoff = STAMP.get() - CACHE_CAP * 4L;
            COL_CACHE.entrySet().removeIf(e -> e.getValue().stamp < cutoff);
        }
        fresh.stamp = STAMP.incrementAndGet();
        CachedCol old = COL_CACHE.putIfAbsent(key, fresh);
        return old != null ? old : fresh;
    }

    private static int indexOfKey(String key) {
        for (int i = 0; i < INDEX_TO_KEY.length; i++) if (INDEX_TO_KEY[i].equals(key)) return i;
        return 0; // plains
    }

    private RegistryEntry<Biome> entryByKey(Registry<Biome> reg, String key, MultiNoiseUtil.MultiNoiseSampler noise, int qx, int qy, int qz) {
        var rk = RegistryKey.of(RegistryKeys.BIOME, Identifier.of("minecraft", key));
        var opt = reg.getEntry(rk);
        if (opt.isPresent()) return opt.get();
        return delegate.getBiome(qx, qy, qz, noise);
    }

    @Override
    public RegistryEntry<Biome> getBiome(int x, int y, int z, MultiNoiseUtil.MultiNoiseSampler noise) {
        Registry<Biome> reg = globalBiomeRegistry;
        if (reg == null) return delegate.getBiome(x, y, z, noise);

        // 契约：BiomeSource.getBiome 的参数是 quart 坐标！转换为方块坐标：
        int blockX = BiomeCoords.toBlock(x);
        int blockY = BiomeCoords.toBlock(y);
        int blockZ = BiomeCoords.toBlock(z);

        if (blockY < -16) {
            return delegate.getBiome(x, y, z, noise);
        }
        CachedCol col = columnFor(blockX >> 4, blockZ >> 4);
        int idx = col.biomeIds[((blockZ >> 2) & 3) * 4 + ((blockX >> 2) & 3)];
        String key = (idx >= 0 && idx < INDEX_TO_KEY.length) ? INDEX_TO_KEY[idx] : "plains";
        return entryByKey(reg, key, noise, x, y, z);
    }

    @Override
    public Set<RegistryEntry<Biome>> getBiomesInArea(int x, int y, int z, int radius, MultiNoiseUtil.MultiNoiseSampler noise) {
        // 与原版一致：入参为方块坐标（原版内部 BiomeCoords.fromBlock(x±radius) 后逐 quart 调 getBiome），逐 quart 全扫不漏小群系
        int minQX = BiomeCoords.fromBlock(x - radius), maxQX = BiomeCoords.fromBlock(x + radius);
        int minQY = BiomeCoords.fromBlock(y - radius), maxQY = BiomeCoords.fromBlock(y + radius);
        int minQZ = BiomeCoords.fromBlock(z - radius), maxQZ = BiomeCoords.fromBlock(z + radius);
        Set<RegistryEntry<Biome>> s = new HashSet<>();
        int stepY = Math.max(1, (maxQY - minQY) / 8); // 垂直方向分层（地表群系不随 y 变，深部层单独抽样）
        for (int qx = minQX; qx <= maxQX; qx++)
            for (int qz = minQZ; qz <= maxQZ; qz++) {
                s.add(getBiome(qx, minQY, qz, noise));
                s.add(getBiome(qx, maxQY, qz, noise));
                for (int qy = minQY; qy <= maxQY; qy += stepY) s.add(getBiome(qx, qy, qz, noise));
            }
        if (s.isEmpty()) s.add(getBiome(BiomeCoords.fromBlock(x), BiomeCoords.fromBlock(y), BiomeCoords.fromBlock(z), noise));
        return s;
    }

    @Override
    public Set<RegistryEntry<Biome>> getBiomes() {
        Registry<Biome> reg = globalBiomeRegistry;
        if (reg == null) return super.getBiomes();
        Set<RegistryEntry<Biome>> s = new LinkedHashSet<>();
        for (String k : INDEX_TO_KEY) {
            var e = reg.getEntry(RegistryKey.of(RegistryKeys.BIOME, Identifier.of("minecraft", k))).orElse(null);
            if (e != null) s.add(e);
        }
        s.addAll(delegate.getBiomes());
        return s;
    }

    @Override
    public com.mojang.datafixers.util.Pair<BlockPos, RegistryEntry<Biome>> locateBiome(int x, int y, int z,
            int radius, Predicate<RegistryEntry<Biome>> predicate, net.minecraft.util.math.random.Random random,
            MultiNoiseUtil.MultiNoiseSampler noise) {
        long deadline = System.nanoTime() + 2_000_000_000L;
        // 原版契约：入参 x,y,z 与 radius 均为方块坐标。以环形步长 4~32 格自适应扫描，找到多个候选取最近
        BlockPos best = null; RegistryEntry<Biome> bestEntry = null;
        int coarse = Math.max(16, radius / 48);
        for (int ring = 0; ring <= radius; ring += coarse) {
            int samples = ring == 0 ? 1 : Math.min(512, Math.max(8, (int) (2 * Math.PI * ring / coarse)));
            for (int i = 0; i < samples; i++) {
                if ((i & 31) == 0 && System.nanoTime() > deadline) break;
                double a = i * (2 * Math.PI / samples);
                int bx = x + (int) Math.round(ring * Math.cos(a)), bz = z + (int) Math.round(ring * Math.sin(a));
                var b = getBiome(BiomeCoords.fromBlock(bx), BiomeCoords.fromBlock(y), BiomeCoords.fromBlock(bz), noise);
                if (predicate.test(b)) {
                    // 局部 4 格精扫邻域以找到精确 4 格边缘
                    for (int dx = -coarse; dx <= coarse; dx += 4) {
                        for (int dz = -coarse; dz <= coarse; dz += 4) {
                            int fx = bx + dx, fz = bz + dz;
                            var fb = getBiome(BiomeCoords.fromBlock(fx), BiomeCoords.fromBlock(y), BiomeCoords.fromBlock(fz), noise);
                            if (predicate.test(fb)) {
                                BlockPos fp = new BlockPos(fx, y, fz);
                                if (best == null || fp.getSquaredDistance(new BlockPos(x, y, z)) < best.getSquaredDistance(new BlockPos(x, y, z))) {
                                    best = fp; bestEntry = fb;
                                }
                            }
                        }
                    }
                }
            }
            if (best != null && ring >= best.getSquaredDistance(new BlockPos(x, y, z)) * 0.0 + coarse * 4 && best.getSquaredDistance(new BlockPos(x, y, z)) < (ring - coarse) * (ring - coarse)) {
                return new com.mojang.datafixers.util.Pair<>(best, bestEntry); // 下一环更近处已不可能超越 best
            }
        }
        return best != null ? new com.mojang.datafixers.util.Pair<>(best, bestEntry) : null;
    }

    public static String classifyKeyStatic(int bx, int bz, long seed, double cycleL, double spawnLat) {
        return GeographyField.sample(bx, bz, seed, cycleL, spawnLat, 96, 23.44, 18.0).biomeKey();
    }

    public static GeographyField.Sample sampleFull(int bx, int bz, long seed, double cycleL, double spawnLat, double yearDays, double obliquity, double doy) {
        return GeographyField.sample(bx, bz, seed, cycleL, spawnLat, yearDays, obliquity, doy);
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
}