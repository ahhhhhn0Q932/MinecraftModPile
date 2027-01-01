package dev.geow.geo;

/**
 * 由 59 项 Java 断言验证通过的参考实现拆分而来，纯 Java 17、零 MC 依赖、无状态多线程安全。
 */
public final class WindMath {
    private WindMath() {}

    public static double coriolisParam(double phiDeg) {
        double s = Math.sin(Math.toRadians(phiDeg)), e = Math.sin(Math.toRadians(8.0));
        return s / Math.sqrt(s * s + e * e);
    }
    public static double pressureGradientZ(double latDeg, double doy) {
        double a = latDeg - ClimateMath.beltShiftDeg(doy);
        return -Math.sin(Math.PI * a / 30.0) * (Math.PI / 30.0);
    }
    public static double[] geostrophicWind(double latDeg, double doy) {
        double gz = pressureGradientZ(latDeg, doy);
        double f = coriolisParam(latDeg);
        double den = Math.copySign(Math.max(Math.abs(f), 0.35), f);
        double vx = gz / den;
        return Math.abs(vx) < 1e-9 ? new double[]{0.0, 0.0} : new double[]{vx / Math.abs(vx), 0.0};
    }
    public static double[] terrainDeflect(double vx, double vz, double dhDx, double dhDz, double strength) {
        double gn = Math.hypot(dhDx, dhDz);
        if (gn < 1e-9) return new double[]{vx, vz};
        double nx = dhDx / gn, nz = dhDz / gn, vd = vx * nx + vz * nz;
        double ox = vx - strength * vd * nx, oz = vz - strength * vd * nz;
        double s0 = Math.hypot(vx, vz), s1 = Math.hypot(ox, oz);
        if (s1 > s0 && s1 > 1e-9) { ox *= s0 / s1; oz *= s0 / s1; }
        return new double[]{ox, oz};
    }
    public static double[] beltTemplateWind(double latDeg, double doy) {
        double phiEff = latDeg - ClimateMath.beltShiftDeg(doy), a = Math.abs(phiEff), hemi = phiEff >= 0 ? 1.0 : -1.0;
        if (a < 7.0) return new double[]{-0.5, 0.5 * hemi};
        if (a < 30.0) return new double[]{-0.8, 0.6 * hemi};
        if (a < 60.0) return new double[]{0.85, -0.5 * hemi};
        return new double[]{0.6, 0.6 * hemi};
    }
    public static double[] windVector(double latDeg, double doy, boolean physicalEnabled, double terrainGradX, double terrainGradZ) {
        double vx, vz;
        if (physicalEnabled) {
            double[] g = geostrophicWind(latDeg, doy);
            double[] t = terrainDeflect(g[0], g[1], terrainGradX, terrainGradZ, 0.85);
            vx = t[0]; vz = t[1];
        } else {
            double[] b = beltTemplateWind(latDeg, doy);
            vx = b[0]; vz = b[1];
        }
        double n = Math.hypot(vx, vz);
        return n < 1e-9 ? new double[]{0.0, 0.0} : new double[]{vx / n, vz / n};
    }
}
