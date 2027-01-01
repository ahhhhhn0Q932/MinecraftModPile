package dev.geow.geo;

import static dev.geow.geo.GeoConstants.*;
import static dev.geow.geo.GeoHashes.*;

/**
 * 由 59 项 Java 断言验证通过的参考实现拆分而来，纯 Java 17、零 MC 依赖、无状态多线程安全。
 */
public final class ClimateMath {
    private ClimateMath() {}

    public static final double[] LAT_ANCHORS = {0, 10, 23.5, 30, 40, 50, 60, 66.56, 75, 90};
    public static final double[] TEMP_ANCHORS = {27, 26, 23, 20, 13, 6, -2, -7.6, -13, -20};

        // ===================== 5. 海陆距离、气压带与降水（预算归一化随机） =====================
    public static double continentality(double landDistanceBlocks) {
            if (landDistanceBlocks <= 0) return 0.0;
            double t = Math.min(1.0, landDistanceBlocks / 3500.0);
            return t * t * (3.0 - 2.0 * t); // smoothstep
        }

    public static double beltShiftDeg(double doy) {
            return BELT_SHIFT_MAX_DEG * (SolarGeometry.declinationDeg(doy) / OBLIQUITY_DEG);
        }

        /** 返回 [气压带类型名, 是否湿润]：0=equatorial_low(湿), 1=subtropical_high(干), 2=westerlies(湿), 3=trade_winds(干), 4=polar_high(干) */
    public static int[] pressureBeltWet(double lat, double doy) {
            // 先判海洋/大气环流气压带（不含季风，用于大洋与一般陆块）
            return pressureBeltWetInternal(lat, doy, false);
        }

        /** 含季风的完整判据：isContinentEastCoast 由海陆位置/风轨迹场决定，东岸夏季受大陆热低压季风槽控制湿润。 */
    public static int[] pressureBeltWetWithMonsoon(double lat, double doy, boolean isContinentEastCoast) {
            return pressureBeltWetInternal(lat, doy, isContinentEastCoast);
        }

    private static int[] pressureBeltWetInternal(double lat, double doy, boolean isEast) {
            double shift = beltShiftDeg(doy);
            double dEq = Math.abs(lat - shift);
            double dSub = Math.min(Math.abs(lat - (25.0 + shift)), Math.abs(lat - (-25.0 + shift)));
            if (dEq <= 8.5) return new int[]{0, 1};
            // 大陆东岸季风效应（海陆热力性质差异）：北半球夏半年（doy 4~44 附近 δ 升/高）东岸吹来自海洋的东南季风，湿润多雨，压过副高下沉
            double s = SolarGeometry.declinationDeg(doy) / OBLIQUITY_DEG; // ∈ [-1, 1]
            if (isEast && Math.abs(lat) >= 5.0 && Math.abs(lat) <= 38.0) {
                // 北半球东岸夏季 s>0 湿，冬季 s<0 干；南半球东岸 s<0 为夏湿
                double wetScore = (lat > 0 ? s : -s);
                if (wetScore > 0.05) return new int[]{5, 1}; // 5 = 季风低压槽(夏雨湿润)
                if (wetScore < -0.05) return new int[]{6, 0}; // 6 = 冬季大陆高压季风(干冷)
            }
            if (dSub <= 6.5) return new int[]{1, 0};
            double dWest = Math.abs(Math.abs(lat) - (45.0 + shift));
            if (dWest <= 10.0) return new int[]{2, 1};
            if (Math.abs(lat) > 65.0) return new int[]{4, 0};
            return new int[]{3, 0};
        }

    public static double tempLatBase(double absPhi) {
            double a = Math.min(90.0, Math.max(0.0, absPhi));
            for (int i = 0; i < LAT_ANCHORS.length - 1; i++) {
                if (a <= LAT_ANCHORS[i + 1]) {
                    double t = (a - LAT_ANCHORS[i]) / (LAT_ANCHORS[i + 1] - LAT_ANCHORS[i]);
                    return TEMP_ANCHORS[i] + t * (TEMP_ANCHORS[i + 1] - TEMP_ANCHORS[i]);
                }
            }
            return TEMP_ANCHORS[TEMP_ANCHORS.length - 1];
        }

        /** 瞬时气候均温（含南北半球 hemi 因子、大陆性振幅、海拔递减与洋流修正）。 */
    public static double temperatureC(double phiDeg, double doy, double continentality, double realAltMeters, double currentTempOffsetC) {
            double s = Math.sin(Math.toRadians(SolarGeometry.declinationDeg(doy))) / Math.sin(Math.toRadians(OBLIQUITY_DEG));
            double hemi = Math.tanh(phiDeg / 15.0);
            double c = Math.max(0.0, Math.min(1.0, continentality));
            double amp = 6.0 + 20.0 * c;
            double lapse = 0.6 * (realAltMeters / 100.0);
            return tempLatBase(Math.abs(phiDeg)) + s * hemi * amp - lapse + currentTempOffsetC;
        }

        /**
         * 预算归一化 12 月降水分配：年预算 = 趋势年均降水 × 年景(±20%)，月度权重归一化分配，12 月之和恒等于年预算！
         * @param trendMonthly 长度为 12 的各月趋势降水
         */
    public static double[] allocateMonthlyRain(double[] trendMonthly, int yearIndex, double varianceStrength) {
            double climSum = 0;
            for (double v : trendMonthly) climSum += v;
            // 无状态年景哈希 → [0.78, 1.22]
            double anomaly = 0.78 + 0.44 * hashUnit(yearIndex, 0, 77777L, 31);
            double budget = climSum * anomaly;
            double maxC = 0, minC = Double.MAX_VALUE;
            for (double v : trendMonthly) { maxC = Math.max(maxC, v); minC = Math.min(minC, v); }
            double seasonality = maxC / Math.max(1.0, minC);
            double damp = 1.0 / (1.0 + 0.15 * Math.log(Math.max(1.0, seasonality)));
            double factor = Math.min(1.0, damp * 1.6);
            double[] raw = new double[12];
            double wSum = 0;
            for (int m = 0; m < 12; m++) {
                // 确定性正态近似（Box-Muller 用两个无状态哈希）
                double u1 = Math.max(1e-6, hashUnit(yearIndex, m, 991L, 13)), u2 = hashUnit(yearIndex, m, 997L, 17);
                double gauss = Math.sqrt(-2.0 * Math.log(u1)) * Math.cos(2.0 * Math.PI * u2);
                double pert = 1.0 + (gauss * varianceStrength) * factor;
                raw[m] = trendMonthly[m] * Math.max(0.2, pert);
                wSum += raw[m];
            }
            double[] out = new double[12];
            for (int m = 0; m < 12; m++) out[m] = budget * (raw[m] / wSum);
            return out;
        }

        /** 12 个指数季节月（每月 8 个游戏日，共 96 天）的趋势降水序列（由移动气压带驱动，保证夏雨或冬雨格局）。 */
    public static double[] trendMonthlyRain(double phi, double baseTrendMm) {
            return trendMonthlyRain(phi, baseTrendMm, true);
        }

    public static double[] trendMonthlyRain(double phi, double baseTrendMm, boolean isEast) {
            double[] out = new double[12];
            for (int m = 0; m < 12; m++) {
                double doy = m * (YEAR_DAYS / 12.0);
                int[] belt = pressureBeltWetWithMonsoon(phi, doy, isEast);
                double wetFactor = switch (belt[0]) {
                    case 0 -> 2.4;  // 赤道低压
                    case 2 -> 1.7;  // 西风带
                    case 5 -> 2.5;  // 季风低压槽（夏雨！）
                    case 1 -> 0.22; // 副高
                    case 6 -> 0.30; // 冬季风（干冷）
                    default -> 0.50;
                };
                // 纬度雨带均值权重基准
                double base = (belt[0] == 0 || belt[0] == 2) ? 1.0 : 0.45;
                // 季风槽随气压带北移（夏季中心北推到 24~30°N，冬季退回低纬）带给大陆东岸的夏雨带
                double shift = beltShiftDeg(doy);
                double monsoonCenter = 18.0 + shift * 1.8;
                double monsoonGain = (phi >= 0 && phi <= 38.0) ? (1.0 + 2.2 * Math.exp(-Math.pow((phi - monsoonCenter) / 10.0, 2.0))) : 1.0;
                out[m] = Math.max(0.1, wetFactor * base * monsoonGain * (baseTrendMm / 14.0));
            }
            return out;
        }

        /** 雨影因子（上风向高差越大降水保留越少，下限 0.15）。 */
    public static double rainShadowFactor(double upwindMeters, double localMeters) {
            double drop = upwindMeters - localMeters;
            if (drop <= 400) return 1.0;
            return Math.max(0.15, 1.0 - 0.85 * Math.min(1.0, (drop - 400.0) / 2000.0));
        }
}
