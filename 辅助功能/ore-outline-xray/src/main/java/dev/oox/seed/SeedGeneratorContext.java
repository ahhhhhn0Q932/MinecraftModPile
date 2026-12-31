package dev.oox.seed;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.HeightLimitView;
import net.minecraft.world.Heightmap;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.source.BiomeAccess;
import net.minecraft.world.biome.source.BiomeCoords;

/**
 * 虚拟世界地形与群系采样：用真实生成器 + NoiseConfig 按需计算地表高度与群系。
 * 只用于种子预测，不访问客户端已加载区块；所有结果来自确定性噪声函数/群系源。
 */
public final class SeedGeneratorContext {

    private final SeedContextResolver.Context ctx;
    private final int minY;
    private final int height;
    private final HeightLimitView heightLimit;
    private final Map<Long, Integer> topCache = new HashMap<>();
    private final BiomeAccess biomeAccess;

    public SeedGeneratorContext(SeedContextResolver.Context ctx) {
        this.ctx = ctx;
        this.minY = ctx.generator.getMinimumY();
        this.height = ctx.generator.getWorldHeight();
        this.heightLimit = HeightLimitView.create(minY, height);
        this.biomeAccess = new BiomeAccess(
                (bx, by, bz) -> ctx.generator.getBiomeSource().getBiome(bx, by, bz, ctx.noiseConfig.getMultiNoiseSampler()),
                BiomeAccess.hashSeed(ctx.seed));
    }

    public SeedContextResolver.Context ctx() {
        return ctx;
    }

    public int minY() {
        return minY;
    }

    public int maxY() {
        return minY + height - 1;
    }

    public HeightLimitView heightLimit() {
        return heightLimit;
    }

    /** 世界地表（OCEAN_FLOOR_WG）高度，带按列缓存。 */
    public int topY(int x, int z) {
        long key = ((long) x & 0xffffffffL) << 32 | ((long) z & 0xffffffffL);
        Integer cached = topCache.get(key);
        if (cached != null) return cached;
        int y = ctx.generator.getHeight(x, z, Heightmap.Type.OCEAN_FLOOR_WG, heightLimit, ctx.noiseConfig);
        topCache.put(key, y);
        return y;
    }

    public void clearTopCache() {
        topCache.clear();
    }

    /** 与生成期 ChunkRegion.getBiome(BlockPos) 一致：经 BiomeAccess 模糊采样。 */
    public RegistryEntry<Biome> biomeAt(int x, int y, int z) {
        return biomeAccess.getBiome(new BlockPos(x, y, z));
    }

    /** 按群系网格坐标直接采样（用于 3×3 区块群系集合的粗略收集）。 */
    public RegistryEntry<Biome> biomeAtCell(int bx, int by, int bz) {
        return ctx.generator.getBiomeSource().getBiome(bx, by, bz, ctx.noiseConfig.getMultiNoiseSampler());
    }
}
