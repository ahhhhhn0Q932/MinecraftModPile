package dev.geow.geo;

/**
 * 由 59 项 Java 断言验证通过的参考实现拆分而来，纯 Java 17、零 MC 依赖、无状态多线程安全。
 */
public final class GeoHashes {
    private GeoHashes() {}

        /** SplitMix64 风格高性能无状态哈希，跨平台 long 运算确定一致。 */
    public static long mix64(long z) {
            z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
            z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
            return z ^ (z >>> 31);
        }

    public static long hashCoords(int cx, int cz, long worldSeed, long salt) {
            long h = mix64(worldSeed ^ salt);
            h = mix64(h ^ ((long) cx * 0x9E3779B97F4A7C15L));
            h = mix64(h ^ ((long) cz * 0xC2B2AE3D27D4EB4FL));
            return h;
        }

        /** [0, 1) 确定性哈希浮点值。 */
    public static double hashUnit(int cx, int cz, long worldSeed, long salt) {
            return (hashCoords(cx, cz, worldSeed, salt) >>> 11) * 0x1.0p-53;
        }

        /** 平滑二维插值值噪声（替代外部 Perlin 的轻量纯数学版，保证独立可单测）。 */
    public static double smoothNoise2(double x, double z, long seed) {
            int xi = (int) Math.floor(x), zi = (int) Math.floor(z);
            double fx = x - xi, fz = z - zi;
            double u = fx * fx * (3.0 - 2.0 * fx), v = fz * fz * (3.0 - 2.0 * fz);
            double a = hashUnit(xi, zi, seed, 11), b = hashUnit(xi + 1, zi, seed, 11);
            double c = hashUnit(xi, zi + 1, seed, 11), d = hashUnit(xi + 1, zi + 1, seed, 11);
            return (a * (1 - u) + b * u) * (1 - v) + (c * (1 - u) + d * u) * v;
        }

    public static double fbm2(double x, double z, long seed, int octaves) {
            double sum = 0, amp = 1.0, freq = 1.0, norm = 0;
            for (int i = 0; i < octaves; i++) {
                sum += (smoothNoise2(x * freq, z * freq, seed + i * 7919L) * 2.0 - 1.0) * amp;
                norm += amp;
                amp *= 0.5;
                freq *= 2.03;
            }
            return sum / norm; // ≈ [-1, 1]
        }
}
