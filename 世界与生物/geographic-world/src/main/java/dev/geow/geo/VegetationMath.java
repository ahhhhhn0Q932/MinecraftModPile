package dev.geow.geo;

import static dev.geow.geo.GeoConstants.*;

/**
 * 由 59 项 Java 断言验证通过的参考实现拆分而来，纯 Java 17、零 MC 依赖、无状态多线程安全。
 */
public final class VegetationMath {
    private VegetationMath() {}

    private static double interpPts(double x, double[][] pts) {
        if (x <= pts[0][0]) return pts[0][1];
        for (int i = 0; i < pts.length - 1; i++) {
            if (x <= pts[i + 1][0]) {
                double t = (x - pts[i][0]) / (pts[i + 1][0] - pts[i][0]);
                return pts[i][1] + t * (pts[i + 1][1] - pts[i][1]);
            }
        }
        return pts[pts.length - 1][1];
    }

    public static double growthRate(double tempC, double moisture01, boolean hardyConifer, boolean underGlassGreenhouse) {
            if (underGlassGreenhouse) {
                // 温室：只要内部温度 > 2℃（温室保温约 +8℃）即可生长，不受严冬休眠限制
                double effT = tempC + 8.0;
                double[][] warm = {{-2, 0}, {4, 0.4}, {14, 0.9}, {25, 1.0}, {35, 0.5}};
                return interpPts(effT, warm);
            }
            double[][] broad = {{-10, 0}, {0, 0}, {5, 0.25}, {12, 0.8}, {22, 1.0}, {30, 0.95}, {35, 0.5}, {45, 0.1}};
            double[][] conif = {{-10, 0}, {-4, 0}, {2, 0.3}, {8, 0.75}, {20, 1.0}, {30, 0.85}, {40, 0.2}};
            double tf = interpPts(tempC, hardyConifer ? conif : broad);
            double wf = Math.max(0.05, Math.min(1.0, moisture01 / 0.45));
            return tf * wf;
        }

    public static int foliageSeasonPhase(double phiDeg, double doy, double tempC, boolean evergreen) {
        if (evergreen && tempC > -12.0) return 2;
        if (tempC < 3.0) return 0;
        double localDoy = (phiDeg >= 0) ? (doy % YEAR_DAYS) : ((doy + YEAR_DAYS / 2.0) % YEAR_DAYS);
        if (localDoy >= 8 && localDoy < 32 && tempC >= 4.0) return 1;
        if (localDoy >= 32 && localDoy < 56 && tempC >= 10.0) return 2;
        if (localDoy >= 56 && localDoy < 80) return 3;
        return 0;
    }
    public static boolean isTropicalSeasonLabel(double phiDeg) { return Math.abs(phiDeg) < 15.0; }
    public static boolean isWetSeasonTropical(double phiDeg, double doy) {
        return Math.abs(phiDeg - ClimateMath.beltShiftDeg(doy)) <= 9.0;
    }
}
