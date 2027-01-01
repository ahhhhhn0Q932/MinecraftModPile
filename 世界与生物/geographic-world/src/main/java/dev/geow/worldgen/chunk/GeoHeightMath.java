package dev.geow.worldgen.chunk;

import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import dev.geow.geo.PlateMath;

/**
 * 宏观地形高度映射（自适应海陆分位数）：
 * 对每个世界种子预先抽样板块原始骨架高度分布，取「第 (1 - 陆地比例) 分位数」为海平分界基准 seaBaseY，
 * 使任意种子生成的大陆占比稳定等于 landFraction（默认 45%），深海与大陆都成规模成块而非碎岛。
 * 表面高度额外做 ±12 格山麓过渡平滑，把板块断层崖壁软化为连续陡坡+山麓（保留山脉宏观走势）。
 */
public final class GeoHeightMath {
    private GeoHeightMath() {}

    private static final Map<Long, double[]> SEED_BASES = new ConcurrentHashMap<>();

    private static double rawSeaLevel(long seed, double landFraction) {
        double[] cached = SEED_BASES.get(seed);
        if (cached != null && Math.abs(cached[1] - landFraction) < 1e-6) return cached[0];
        double[] samples = new double[6000];
        for (int i = 0; i < 6000; i++) {
            double u = ((i * 0.61803398875) % 1.0) - 0.5;
            double v = ((i * 0.38196601125 + 0.12345) % 1.0) - 0.5;
            samples[i] = PlateMath.samplePlateSkeleton(u * 400000.0, v * 400000.0, seed, 3000.0).heightY();
        }
        Arrays.sort(samples);
        double frac = Math.max(0.15, Math.min(0.85, 1.0 - landFraction));
        int idx = Math.min(samples.length - 1, Math.max(0, (int) (samples.length * frac)));
        double rawSea = samples[idx];
        SEED_BASES.put(seed, new double[]{rawSea, landFraction});
        return rawSea;
    }

    /** 单列原始高度（未平滑）：海陆分位数映射 + 山系强度缩放。 */
    private static double rawHeight(double x, double z, long seed, double minY, double maxY, double landFraction) {
        double raw = PlateMath.samplePlateSkeleton(x, z, seed, 3000.0).heightY();
        double seaRaw = rawSeaLevel(seed, landFraction);
        double h;
        if (raw < seaRaw) {
            double diff = Math.max(0.0, seaRaw - raw);
            double t = Math.min(1.0, diff / 75.0);
            h = 59.0 - 93.0 * Math.pow(t, 0.7); // 海沟/深海盆地下探至 Y≈-34
        } else {
            double excess = raw - seaRaw;
            double strength = dev.geow.GeoConfig.get().plateStrength > 0 ? dev.geow.GeoConfig.get().plateStrength : 1.35;
            double headroom = Math.max(0.0, (maxY - 240.0));
            double span = 150.0 + headroom * (0.72 * strength);
            double t = 1.0 - Math.exp(-excess / 95.0);
            h = 68.0 + span * Math.pow(t, 1.55);
        }
        return Math.max(minY + 6, Math.min(maxY - 4, h));
    }

    /** 地表高度：5 点宽核山麓平滑，软化断层陡崖为自然山坡。 */
    public static double surfaceHeight(double x, double z, long seed, double minY, double maxY, double landFraction) {
        double h = rawHeight(x, z, seed, minY, maxY, landFraction);
        double hN = rawHeight(x, z + 12, seed, minY, maxY, landFraction);
        double hS = rawHeight(x, z - 12, seed, minY, maxY, landFraction);
        double hE = rawHeight(x + 12, z, seed, minY, maxY, landFraction);
        double hW = rawHeight(x - 12, z, seed, minY, maxY, landFraction);
        return (h * 4 + hN + hS + hE + hW) / 8.0;
    }
}