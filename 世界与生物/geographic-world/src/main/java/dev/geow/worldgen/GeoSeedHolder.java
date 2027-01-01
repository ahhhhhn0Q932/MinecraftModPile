package dev.geow.worldgen;

import dev.geow.worldgen.biome.GeoBiomeSource;

/** 当前服务端世界的真实种子与动态生物群系注册表持有者（BiomeSource 实例内不存种子字段）。 */
public final class GeoSeedHolder {
    private GeoSeedHolder() {}
    private static volatile long seed = 0L;
    public static void setSeed(long s) { seed = s; GeoBiomeSource.setWorldSeed(s); }
    public static long getSeed() { return seed; }
}
