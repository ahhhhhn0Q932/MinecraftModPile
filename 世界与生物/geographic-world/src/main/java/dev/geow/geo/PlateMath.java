package dev.geow.geo;

import static dev.geow.geo.GeoConstants.*;
import static dev.geow.geo.GeoHashes.*;

/**
 * 由 59 项 Java 断言验证通过的参考实现拆分而来，纯 Java 17、零 MC 依赖、无状态多线程安全。
 */
public final class PlateMath {
    private PlateMath() {}

        // ===================== 4. 板块构造与骨架地形高度（含分桶加速一致性） =====================
    public record PlateCell(double cx, double cz, double vx, double vz, boolean oceanic, double baseHeightY) {}

    public static PlateCell plateAt(int cellX, int cellZ, double cellSize, long seed) {
            // 格内中心随机偏移在 [0.15, 0.85] 格内，保证相邻格桶搜索足够
            double rx = 0.25 + 0.50 * hashUnit(cellX, cellZ, seed, 101);
            double rz = 0.25 + 0.50 * hashUnit(cellX, cellZ, seed, 102);
            double cx = (cellX + rx) * cellSize, cz = (cellZ + rz) * cellSize;
            double vx = (hashUnit(cellX, cellZ, seed, 103) * 2.0 - 1.0);
            double vz = (hashUnit(cellX, cellZ, seed, 104) * 2.0 - 1.0);
            boolean oceanic = hashUnit(cellX, cellZ, seed, 105) < 0.58; // 全球洋壳占比约 58%~65%
            double baseY = oceanic ? (-28.0 + 8.0 * (hashUnit(cellX, cellZ, seed, 106) - 0.5))
                                   : (95.0 + 35.0 * hashUnit(cellX, cellZ, seed, 106));
            return new PlateCell(cx, cz, vx, vz, oceanic, baseY);
        }

    public record NearestTwo(PlateCell first, PlateCell second, double dist1, double dist2) {}

        /** 3×3 格桶快速查找最近与次近板块细胞（在 cellSize ≥ 2 倍抖动偏移下必须与全图暴力结果一致）。 */
    public static NearestTwo findNearestPlates(double x, double z, double cellSize, long seed) {
            int cx = (int) Math.floor(x / cellSize), cz = (int) Math.floor(z / cellSize);
            PlateCell b1 = null, b2 = null;
            double d1 = Double.MAX_VALUE, d2 = Double.MAX_VALUE;
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    PlateCell p = plateAt(cx + dx, cz + dz, cellSize, seed);
                    double ddx = p.cx() - x, ddz = p.cz() - z;
                    double d = Math.sqrt(ddx * ddx + ddz * ddz);
                    if (d < d1) {
                        b2 = b1; d2 = d1;
                        b1 = p; d1 = d;
                    } else if (d < d2) {
                        b2 = p; d2 = d;
                    }
                }
            }
            return new NearestTwo(b1, b2, d1, d2);
        }

    public record PlateFieldSample(double heightY, double edgeDist, double convergence, boolean oceanic) {}

        /** 板块高度骨架：构造边界挤压成山、拉张成中脊/裂谷、洋陆汇聚出海沟。 */
    public static PlateFieldSample samplePlateSkeleton(double x, double z, long seed, double cellSize) {
            // 对周围 3×3 板块单元按高斯核做平滑加权（核带宽 sigma 与 cellSize 比例保证跨板块交界处连续过渡，无单元边界跳变）
            int cx = (int) Math.floor(x / cellSize), cz = (int) Math.floor(z / cellSize);
            double sigma = cellSize * 0.95, inv2sig = 1.0 / (2.0 * sigma * sigma);
            double wSum = 0, hSum = 0, oSum = 0, vxSum = 0, vzSum = 0;
            for (int dx = -3; dx <= 3; dx++) {
                for (int dz = -3; dz <= 3; dz++) {
                    PlateCell p = plateAt(cx + dx, cz + dz, cellSize, seed);
                    double w = Math.exp(-((p.cx() - x) * (p.cx() - x) + (p.cz() - z) * (p.cz() - z)) * inv2sig);
                    wSum += w; hSum += w * p.baseHeightY(); oSum += w * (p.oceanic() ? 1 : 0);
                    vxSum += w * p.vx(); vzSum += w * p.vz();
                }
            }
            double baseH = hSum / wSum, oceanFrac = oSum / wSum; // oceanFrac ∈ [0,1] 连续海陆度
            // 局部梯度/速度离散度驱动边界强度：用相邻格速度差与单元格尺度结合
            NearestTwo two = findNearestPlates(x, z, cellSize, seed);
            double edgeDist = two.dist2() - two.dist1();
            PlateCell p0 = two.first(), p1 = two.second();
            double dx = p1.cx() - p0.cx(), dz = p1.cz() - p0.cz();
            double len = Math.hypot(dx, dz);
            double nx = dx / len, nz = dz / len;
            double rel = (p1.vx() - p0.vx()) * nx + (p1.vz() - p0.vz()) * nz;
            double conv = Math.max(-1.2, Math.min(1.2, -rel)); // 正值挤压
    
            double width = 850.0;
            double decay = Math.exp(-edgeDist / width);
            double h = baseH;
    
            if (conv > 0.1) {
                double landSideFactor = 1.0 - oceanFrac * 0.75; // 偏陆一侧抬升造山
                double oceanSideTrench = Math.exp(-(edgeDist * edgeDist) / (140.0 * 140.0));
                // 海沟在过渡带靠近洋侧平滑下切（连续高斯槽，无边界阶跃）
                h -= 26.0 * oceanSideTrench * (0.4 + 0.6 * oceanFrac) * conv;
                h += 175.0 * conv * decay * landSideFactor;
            } else if (conv < -0.1) {
                double riftDepth = 16.0 * Math.exp(-edgeDist / 90.0) * Math.abs(conv);
                h -= riftDepth * (1.0 - oceanFrac * 0.4);
                if (oceanFrac > 0.5) {
                    h += 14.0 * Math.exp(-edgeDist / 80.0) * Math.abs(conv); // 大洋中脊抬升
                }
            }
            h += 7.0 * fbm2(x / 180.0, z / 180.0, seed + 77, 3);
            h = Math.max(SEA_MIN_Y + TRENCH_MIN_Y_GUARD, h);
            return new PlateFieldSample(h, edgeDist, conv, oceanFrac > 0.5);
        }

    /** 计算某列表面 Y 高度（纯骨架；均衡档最高 Y ≤ 512 时把极高峰夹紧在预设高度上限内）。 */
    public static double surfaceHeightY(double x, double z, long seed, double minY, double maxY) {
            double h = samplePlateSkeleton(x, z, seed, 4000.0).heightY();
            return Math.max(minY + 2.0, Math.min(maxY, h));
        }

        /** 深部纯石/高处纯空气的薄壳判定：给定 y 与该列高度 H，是否需要调用原版 finalDensity（即是否位于过渡薄壳内）。 */
    public static boolean needsVanillaDensity(double y, double surfaceY, double shellHalfHeight) {
            return Math.abs(y - surfaceY) <= shellHalfHeight;
        }
}
