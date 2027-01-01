package dev.geow.geo;

import static dev.geow.geo.GeoConstants.*;

/**
 * 由 59 项 Java 断言验证通过的参考实现拆分而来，纯 Java 17、零 MC 依赖、无状态多线程安全。
 */
public final class LatitudeMath {
    private LatitudeMath() {}

        /** 纬度正弦周期：φ(z) = 90° · sin(2π · (Z0 − z) / L)。必须先对相位 mod L 防大坐标精度丢失。 */
    public static double latitudeDeg(double z, double cycleL, double zOffset) {
            double dzNorth = (zOffset - z) % cycleL; // 向北距离：z 越小（越北）dzNorth 越大
            if (dzNorth < 0) dzNorth += cycleL;       // 归一到 [0, L)
            return 90.0 * Math.sin(2.0 * Math.PI * dzNorth / cycleL);
        }

    public static double defaultLatitudeDeg(double z) {
            return latitudeDeg(z, DEFAULT_CYCLE_L, DEFAULT_Z_OFFSET);
        }

        /** 反解纬度 phiTarget（度，[-90,90]）在指定支上的精确 z（branch=1 为 z < Z_offset 北半球支）。 */
    public static double zOfLatitude(double phiDeg, int branch, double cycleL, double zOffset) {
            double clamped = Math.max(-90.0, Math.min(90.0, phiDeg));
            double u = (cycleL / (2.0 * Math.PI)) * Math.asin(clamped / 90.0);
            return branch == 1 ? (zOffset - u) : (zOffset - (cycleL / 2.0 - u));
        }
}
