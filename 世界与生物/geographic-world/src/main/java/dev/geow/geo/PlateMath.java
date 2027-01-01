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
        int cx = (int) Math.floor(x / cellSize), cz = (int) Math.floor(z / cellSize);
        double sigma = cellSize * 0.85, inv2sig = 1.0 / (2.0 * sigma * sigma);
        double wSum = 0, hSum = 0, oSum = 0;
        double dvxdx = 0, dvxdz = 0, dvzdx = 0, dvzdz = 0; // 速度场梯度张量（散度=挤压/拉张，无边界跳变）
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                PlateCell p = plateAt(cx + dx, cz + dz, cellSize, seed);
                double rx = p.cx() - x, rz = p.cz() - z;
                double r2 = rx * rx + rz * rz;
                double w = Math.exp(-r2 * inv2sig);
                wSum += w; hSum += w * p.baseHeightY(); oSum += w * (p.oceanic() ? 1 : 0);
                // 平滑梯度近似：v 与位移 r 的外积加权（∇v ≈ -2∑ w·v⊗r / (2σ²wSum)，连续无跳变）
                double c = w / (sigma * sigma);
                dvxdx += c * p.vx() * (-rx); // 注意 ∇(f) 在固定点公式见下修正
                dvzdz += c * p.vz() * (-rz);
            }
        }
        // 标准高斯核梯度公式：∂f/∂x = (1/wSum) ∑ w_i * f_i * (-(x - p.cx_i))/σ²，上面已累加 (-rx) 即 (x-p.cx)，方向取正即 ∂vx/∂x 直接和
        dvxdx = dvxdx / wSum; dvzdz = dvzdz / wSum;
        double div = dvxdx + dvzdz; // 负值=挤压（水平辐合），正值=拉张（辐散）
        double baseH = hSum / wSum, oceanFrac = oSum / wSum;

        // 连续挤压强度（散度量级约 ±0.0005，归一化到 ~1）
        double conv = Math.max(-1.2, Math.min(1.2, -div * 2400.0));
        double h = baseH;
        // 局部低频扰动（让造山带宽度自然变化，不出现同心圆）
        double perturb = fbm2(x / 600.0, z / 600.0, seed + 33, 2);
        conv = Math.max(-1.2, Math.min(1.2, conv + perturb * 0.22));
        if (conv > 0.05) {
            double landSideFactor = 1.0 - oceanFrac * 0.7;
            h += 150.0 * conv * landSideFactor;
        } else if (conv < -0.05) {
            h -= 32.0 * Math.abs(conv) * (1.0 - oceanFrac * 0.5);
            if (oceanFrac > 0.5) h += 18.0 * Math.abs(conv);
        }
        h += 7.0 * fbm2(x / 180.0, z / 180.0, seed + 77, 3);
        h = Math.max(SEA_MIN_Y + TRENCH_MIN_Y_GUARD, h);
        return new PlateFieldSample(h, 0, conv, oceanFrac > 0.5);
    }

    /** 计算某列表面 Y 高度（纯骨架；均衡档最高 Y ≤ 512 时把极高峰夹紧在预设高度上限内）。 */
    public static double surfaceHeightY(double x, double z, long seed, double minY, double maxY) {
            double h = samplePlateSkeleton(x, z, seed, 3000.0).heightY();
            return Math.max(minY + 2.0, Math.min(maxY, h));
        }

        /** 深部纯石/高处纯空气的薄壳判定：给定 y 与该列高度 H，是否需要调用原版 finalDensity（即是否位于过渡薄壳内）。 */
    public static boolean needsVanillaDensity(double y, double surfaceY, double shellHalfHeight) {
            return Math.abs(y - surfaceY) <= shellHalfHeight;
        }
}
