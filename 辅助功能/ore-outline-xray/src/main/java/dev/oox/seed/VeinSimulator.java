package dev.oox.seed;

import java.util.BitSet;
import net.minecraft.block.BlockState;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.random.Random;
import net.minecraft.world.gen.feature.OreFeatureConfig;

/**
 * 原版 OreFeature / ScatteredOreFeature 矿脉展开算法的精确复刻（1.20.1）。
 * 与 net.minecraft.world.gen.feature.OreFeature#generateVeinPart 及 ScatteredOreFeature#generate
 * 保持相同的随机数消耗顺序与椭球判定顺序。
 */
public final class VeinSimulator {

    private VeinSimulator() {}

    /** 供矿脉模拟写入/读取方块的虚拟世界视图。 */
    public interface World {
        BlockState getState(int x, int y, int z);
        void setState(int x, int y, int z, BlockState state);
        boolean isOutOfHeightLimit(int y);
        boolean isValidForSetBlock(int x, int y, int z);
        boolean sectionExists(int y);
        int getTopY(int x, int z);
    }

    /** 复刻 OreFeature.generate + generateVeinPart。返回是否有方块被放置。 */
    public static boolean generateOre(World world, Random random, int originX, int originY, int originZ,
                                      OreFeatureConfig config) {
        float f = random.nextFloat() * (float) Math.PI;
        float g = (float) config.size / 8.0f;
        int i = MathHelper.ceil(((float) config.size / 16.0f * 2.0f + 1.0f) / 2.0f);
        double d = (double) originX + Math.sin(f) * (double) g;
        double e = (double) originX - Math.sin(f) * (double) g;
        double h = (double) originZ + Math.cos(f) * (double) g;
        double j = (double) originZ - Math.cos(f) * (double) g;
        double l = originY + random.nextInt(3) - 2;
        double m = originY + random.nextInt(3) - 2;
        int n = originX - MathHelper.ceil(g) - i;
        int o = originY - 2 - i;
        int p = originZ - MathHelper.ceil(g) - i;
        int q = 2 * (MathHelper.ceil(g) + i);
        int r = 2 * (2 + i);
        for (int s = n; s <= n + q; ++s) {
            for (int t = p; t <= p + q; ++t) {
                if (o > world.getTopY(s, t)) continue;
                return generateVeinPart(world, random, config, d, e, h, j, l, m, n, o, p, q, r);
            }
        }
        return false;
    }

    private static boolean generateVeinPart(World world, Random random, OreFeatureConfig config,
                                            double startX, double endX, double startZ, double endZ,
                                            double startY, double endY,
                                            int x, int y, int z, int horizontalSize, int verticalSize) {
        int placed = 0;
        BitSet bitSet = new BitSet(horizontalSize * verticalSize * horizontalSize);
        int size = config.size;
        double[] ds = new double[size * 4];
        for (int k = 0; k < size; ++k) {
            float f = (float) k / (float) size;
            double d = MathHelper.lerp(f, startX, endX);
            double e = MathHelper.lerp(f, startY, endY);
            double g = MathHelper.lerp(f, startZ, endZ);
            double h = random.nextDouble() * (double) size / 16.0;
            double l = ((double) (MathHelper.sin((float) Math.PI * f) + 1.0f) * h + 1.0) / 2.0;
            ds[k * 4] = d;
            ds[k * 4 + 1] = e;
            ds[k * 4 + 2] = g;
            ds[k * 4 + 3] = l;
        }
        for (int k = 0; k < size - 1; ++k) {
            if (ds[k * 4 + 3] <= 0.0) continue;
            for (int m = k + 1; m < size; ++m) {
                if (ds[m * 4 + 3] <= 0.0) continue;
                double h = ds[k * 4 + 3] - ds[m * 4 + 3];
                double d = ds[k * 4] - ds[m * 4];
                double e = ds[k * 4 + 1] - ds[m * 4 + 1];
                double g = ds[k * 4 + 2] - ds[m * 4 + 2];
                if (!(h * h > d * d + e * e + g * g)) continue;
                if (h > 0.0) {
                    ds[m * 4 + 3] = -1.0;
                } else {
                    ds[k * 4 + 3] = -1.0;
                }
            }
        }
        for (int m = 0; m < size; ++m) {
            double radius = ds[m * 4 + 3];
            if (radius < 0.0) continue;
            double cx = ds[m * 4];
            double cy = ds[m * 4 + 1];
            double cz = ds[m * 4 + 2];
            int minX = Math.max(MathHelper.floor(cx - radius), x);
            int minY = Math.max(MathHelper.floor(cy - radius), y);
            int minZ = Math.max(MathHelper.floor(cz - radius), z);
            int maxX = Math.max(MathHelper.floor(cx + radius), minX);
            int maxY = Math.max(MathHelper.floor(cy + radius), minY);
            int maxZ = Math.max(MathHelper.floor(cz + radius), minZ);
            for (int bx = minX; bx <= maxX; ++bx) {
                double u = ((double) bx + 0.5 - cx) / radius;
                if (!(u * u < 1.0)) continue;
                for (int by = minY; by <= maxY; ++by) {
                    double w = ((double) by + 0.5 - cy) / radius;
                    if (!(u * u + w * w < 1.0)) continue;
                    blockLoop:
                    for (int bz = minZ; bz <= maxZ; ++bz) {
                        double ab = ((double) bz + 0.5 - cz) / radius;
                        if (!(u * u + w * w + ab * ab < 1.0)) continue;
                        if (world.isOutOfHeightLimit(by)) continue;
                        int bitIndex = bx - x + (by - y) * horizontalSize
                                + (bz - z) * horizontalSize * verticalSize;
                        if (bitSet.get(bitIndex)) continue;
                        bitSet.set(bitIndex);
                        if (!world.isValidForSetBlock(bx, by, bz) || !world.sectionExists(by)) continue;
                        BlockState state = world.getState(bx, by, bz);
                        for (OreFeatureConfig.Target target : config.targets) {
                            if (!shouldPlace(state, world, random, config, target, bx, by, bz)) continue;
                            world.setState(bx, by, bz, target.state);
                            ++placed;
                            continue blockLoop;
                        }
                    }
                }
            }
        }
        return placed > 0;
    }

    /** 复刻 ScatteredOreFeature.generate（远古残骸）。 */
    public static boolean generateScattered(World world, Random random, int originX, int originY, int originZ,
                                            OreFeatureConfig config) {
        int count = random.nextInt(config.size + 1);
        for (int j = 0; j < count; ++j) {
            int spread = Math.min(j, 7);
            int dx = getSpread(random, spread);
            int dy = getSpread(random, spread);
            int dz = getSpread(random, spread);
            int x = originX + dx;
            int y = originY + dy;
            int z = originZ + dz;
            if (world.isOutOfHeightLimit(y)) continue;
            if (!world.isValidForSetBlock(x, y, z)) continue;
            BlockState state = world.getState(x, y, z);
            for (OreFeatureConfig.Target target : config.targets) {
                if (!shouldPlace(state, world, random, config, target, x, y, z)) continue;
                if (world.sectionExists(y)) {
                    world.setState(x, y, z, target.state);
                }
                break;
            }
        }
        return true;
    }

    private static int getSpread(Random random, int spread) {
        return Math.round((random.nextFloat() - random.nextFloat()) * (float) spread);
    }

    /** 复刻 OreFeature.shouldPlace。 */
    public static boolean shouldPlace(BlockState state, World world, Random random,
                                      OreFeatureConfig config, OreFeatureConfig.Target target,
                                      int x, int y, int z) {
        if (!target.target.test(state, random)) return false;
        if (shouldNotDiscard(random, config.discardOnAirChance)) return true;
        return !isExposedToAir(world, x, y, z);
    }

    private static boolean shouldNotDiscard(Random random, float chance) {
        if (chance <= 0.0f) return true;
        if (chance >= 1.0f) return false;
        return random.nextFloat() >= chance;
    }

    private static boolean isExposedToAir(World world, int x, int y, int z) {
        return world.getState(x + 1, y, z).isAir()
                || world.getState(x - 1, y, z).isAir()
                || world.getState(x, y + 1, z).isAir()
                || world.getState(x, y - 1, z).isAir()
                || world.getState(x, y, z + 1).isAir()
                || world.getState(x, y, z - 1).isAir();
    }
}
