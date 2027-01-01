package dev.geow.worldgen.chunk;

import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import dev.geow.geo.PlateMath;

/**
 * 宏观地形高度映射（自适应海陆分位数）：
 * 对每个世界种子预先抽样板块原始骨架高度分布，取「第 (1 - 陆地比例) 分位数」为海平分界基准 seaBaseY，
 * 使任意种子生成的大陆占比稳定等于 landFraction（默认 45%），深海与大陆都成规模成块而非碎岛。
 */
public final class GeoHeightMath {
    private GeoHeightMath() {}

    private static final Map<Long, double[]> SEED_BASES = new ConcurrentHashMap<>();

    /** 计算并缓存该种子的原始海平分界高度 rawSea（数组缓存 6 秒由生成器注入的上限参数记录，首次计算约 3ms） */
    private static double rawSeaLevel(long seed, double landFraction) {
        double[] cached = SEED_BASES.get(seed);
        if (cached != null && Math.abs(cached[1] - landFraction) < 1e-6) return cached[0];
        double[] samples = new double[6000];
        int k = 0;
        for (int i = 0; i < 6000; i++) {
            // 使用确定性低差异分布（黄金比例步进）在 [-200000, 200000] 大范围均匀采样
            double u = ((i * 0.61803398875) % 1.0) - 0.5;
            double v = ((i * 0.38196601125 + 0.12345) % 1.0) - 0.5;
            samples[i] = PlateMath.samplePlateSkeleton(u * 400000.0, v * 400000.0, seed, 4000.0).heightY();
            k++;
        }
        Arrays.sort(samples);
        double frac = Math.max(0.15, Math.min(0.85, 1.0 - landFraction)); // 排在前 frac 比例的是海洋
        int idx = Math.min(samples.length - 1, Math.max(0, (int) (samples.length * frac)));
        double rawSea = samples[idx];
        SEED_BASES.put(seed, new double[]{rawSea, landFraction});
        return rawSea;
    }

    public static double surfaceHeight(double x, double z, long seed, double minY, double maxY, double landFraction) {
        double raw = PlateMath.samplePlateSkeleton(x, z, seed, 4000.0).heightY();
        double seaRaw = rawSeaLevel(seed, landFraction);
        double seaY = 64.0;
        double h;
        if (raw < seaRaw) {
            double diff = Math.max(0.0, seaRaw - raw);
            double t = Math.min(1.0, diff / 75.0);
            h = 59.0 - 93.0 * Math.pow(t, 0.7); // 海沟/深海盆地下探至 Y≈-34，符合深海设计
        } else {
            double excess = raw - seaRaw;
            // 山系强度缩放（默认 1.35 雄伟档）
            double strength = dev.geow.GeoConfig.get().plateStrength > 0 ? dev.geow.GeoConfig.get().plateStrength : 1.35;
            // 当维度上限放宽到 Y=640 时，把多余垂直空间留给造山带：
            double headroom = Math.max(0.0, (maxY - 240.0)); // 320 高度域时为 ~78，640 高度域时为 ~398
            double span = 150.0 + headroom * (0.55 * strength);
            // 用分段幂指数：低海拔平缓、高山陡升形成连续大雪山
            double t = 1.0 - Math.exp(-excess / 95.0);
            h = 68.0 + span * Math.pow(t, 1.35);
        }
        return Math.max(minY + 6, Math.min(maxY - 4, h));
    }
}
