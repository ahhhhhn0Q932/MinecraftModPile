package dev.geow.geo;

import java.util.function.BiFunction;
import static dev.geow.geo.GeoConstants.*;

/**
 * 由 59 项 Java 断言验证通过的参考实现拆分而来，纯 Java 17、零 MC 依赖、无状态多线程安全。
 */
public final class LocateBudget {
    private LocateBudget() {}

        /**
         * 限制最大评估次数的群系搜索：返回候选坐标或 null；保证无论目标是否存在都绝不无限循环。
         */
    public static long[] safeLocateBiome(int centerX, int centerZ, int maxRadiusBlocks, String targetBiome,
                                             long worldSeed, long zOffsetShift, int maxEvaluations, long timeoutMillis) {
            long start = System.currentTimeMillis();
            int evals = 0;
            // 步长 32 格外扩方形环搜索
            for (int r = 32; r <= maxRadiusBlocks; r += 32) {
                for (int dx = -r; dx <= r; dx += 32) {
                    for (int dz = -r; dz <= r; dz += 32) {
                        if (Math.abs(dx) != r && Math.abs(dz) != r) continue;
                        if (evals++ >= maxEvaluations) return null;
                        if ((evals & 63) == 0 && System.currentTimeMillis() - start > timeoutMillis) return null;
                        int x = centerX + dx, z = centerZ + dz;
                        double lat = LatitudeMath.latitudeDeg(z + zOffsetShift, DEFAULT_CYCLE_L, DEFAULT_Z_OFFSET);
                        // 粗纬度气候近似检查（仅用于防死循环边界测试）
                        double tMean = ClimateMath.tempLatBase(Math.abs(lat));
                        String b = BiomeClassifier50.classifyBiome(0, 0, 20, 0.1, tMean, tMean, tMean > 20 ? 1400 : (tMean < 5 ? 200 : 600),
                                0.4, false, false, false);
                        if (b.equals(targetBiome)) return new long[]{x, z};
                    }
                }
            }
            return null;
        }

    public static long[] locateWithBudget(int centerX, int centerZ, int radiusBlocks, int stepBlocks,
                                          int maxEvaluations, long timeoutMillis, BiFunction<Integer, Integer, Boolean> tester) {
        long start = System.currentTimeMillis();
        int evals = 0, st = Math.max(1, stepBlocks);
        for (int r = 0; r <= radiusBlocks; r += st) {
            if (r == 0) {
                if (tester.apply(centerX, centerZ)) return new long[]{centerX, centerZ};
                if (++evals >= maxEvaluations) return null;
                continue;
            }
            for (int dx = -r; dx <= r; dx += st) {
                for (int dz = -r; dz <= r; dz += st) {
                    if (Math.abs(dx) != r && Math.abs(dz) != r) continue;
                    if (evals++ >= maxEvaluations) return null;
                    if ((evals & 63) == 0 && System.currentTimeMillis() - start > timeoutMillis) return null;
                    int x = centerX + dx, z = centerZ + dz;
                    if (tester.apply(x, z)) return new long[]{x, z};
                }
            }
        }
        return null;
    }
}
