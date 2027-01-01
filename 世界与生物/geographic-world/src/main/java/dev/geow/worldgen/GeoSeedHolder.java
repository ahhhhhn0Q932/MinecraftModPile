package dev.geow.worldgen;

import dev.geow.worldgen.biome.GeoBiomeSource;

public final class GeoSeedHolder {
    private GeoSeedHolder() {}
    private static volatile long seed = 0L;
    public static void setSeed(long s) { seed = s; GeoBiomeSource.setWorldSeed(s); }
    public static void setSeedRaw(long s) { seed = s; }
    public static long getSeed() { return seed; }
}
