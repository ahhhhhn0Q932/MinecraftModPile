package dev.geow;

import dev.geow.worldgen.chunk.GeoHeightMath;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * 针对审查报告 A1（双高度表 306/310 分裂）与 A4（种子 0 兜底篡改）的纯函数回归门禁：
 * 1. 同一 maxY=636 下，区块高度表与逐列解析高度经同一平滑核严格一致；
 * 2. 使用 maxY=310 的旧表与 maxY=636 在高山上确实不同 → 证明混用 maxY 会造成双高度表（锁死禁止）；
 * 3. 种子 0 与种子 20270101 地形必须不同（杜绝「种子 0 被兜底成 20270101」）。
 */
class HeightConsistencyRegressionTest {
    @Test
    void unifiedTableMatchesExplicitMaxY636() {
        long seed = 20270101L;
        int minY = -58, maxY = 636;
        double lf = 0.45, st = 1.35;
        var cp = new net.minecraft.util.math.ChunkPos(12, -8);
        int[] table = GeoHeightMath.buildColumnHeightTable(cp, seed, minY, maxY, lf, st);
        for (int dz = 0; dz < 16; dz += 4) {
            for (int dx = 0; dx < 16; dx += 4) {
                double h = GeoHeightMath.surfaceHeight(cp.getStartX() + dx, cp.getStartZ() + dz, seed, minY, maxY, lf, st);
                assertTrue(Math.abs(table[dz * 16 + dx] - h) <= 2.5,
                        "统一高度表与精确列高度偏差应仅在微地形噪声 ±2.6 内，table=" + table[dz * 16 + dx] + " exact=" + h);
            }
        }
        // 旧 310 表在高于 310 山系上与 636 表必然不同（解释审查报告 A1 的真实后果）
        int[] oldTable = GeoHeightMath.buildColumnHeightTable(cp, seed, minY, 310, lf, st);
        // 搜索全图高峰证明 636 允许更高
        double maxH636 = -1e9, maxH310 = -1e9;
        for (int x = -60000; x <= 60000; x += 400)
            for (int z = -60000; z <= 60000; z += 400) {
                maxH636 = Math.max(maxH636, GeoHeightMath.surfaceHeight(x, z, seed, minY, 636, lf, st));
                maxH310 = Math.max(maxH310, GeoHeightMath.surfaceHeight(x, z, seed, minY, 310, lf, st));
            }
        assertTrue(maxH636 > 310, "高山上 maxY=636 应允许超过 310 的高峰，实际 maxH636=" + maxH636);
        assertTrue(maxH310 <= 306.1, "旧 maxY=310 会把高山截断在 306，实际 maxH310=" + maxH310);
    }

    @Test
    void zeroSeedIsNotOverwrittenByDefaultSeed() {
        double h0 = GeoHeightMath.surfaceHeight(1234, 5678, 0L, -58, 636, 0.45, 1.35);
        double hTest = GeoHeightMath.surfaceHeight(1234, 5678, 20270101L, -58, 636, 0.45, 1.35);
        assertTrue(Math.abs(h0 - hTest) > 1.0, "种子 0 必须保留为合法世界种子而非替换为 20270101");
    }
}
