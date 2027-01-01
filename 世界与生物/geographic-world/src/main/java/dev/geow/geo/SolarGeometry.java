package dev.geow.geo;

import static dev.geow.geo.GeoConstants.*;

/**
 * 由 59 项 Java 断言验证通过的参考实现拆分而来，纯 Java 17、零 MC 依赖、无状态多线程安全。
 */
public final class SolarGeometry {
    private SolarGeometry() {}

        /** 单调 timeOfDay 太阳时角（绝不 % 24000，绝不用 getTime()，含经度时差东加西减）。 */
    public static double localHourAngleDeg(long timeOfDay, double x, double lonCycleL) {
            return ((timeOfDay - 6000.0) / 1000.0) * 15.0 + (360.0 * x / lonCycleL);
        }

    public static double localHourAngleDeg(long timeOfDay, double x) {
            return localHourAngleDeg(timeOfDay, x, DEFAULT_LON_CYCLE);
        }

        /** 连续年内太阳赤纬 δ（支持连续小数 doy 供恒星时连续计算）。 */
    public static double declinationDeg(double doyContinuous, double yearDays) {
            return OBLIQUITY_DEG * Math.sin(2.0 * Math.PI * (doyContinuous % yearDays) / yearDays);
        }

    public static double declinationDeg(double doy) {
            return declinationDeg(doy, YEAR_DAYS);
        }

        /** 太阳高度角 h（度）。 */
    public static double solarAltitudeDeg(double phiDeg, double deltaDeg, double hourAngleDeg) {
            double a = Math.toRadians(phiDeg), d = Math.toRadians(deltaDeg), h = Math.toRadians(hourAngleDeg);
            double v = Math.sin(a) * Math.sin(d) + Math.cos(a) * Math.cos(d) * Math.cos(h);
            return Math.toDegrees(Math.asin(Math.max(-1.0, Math.min(1.0, v))));
        }

        /** 天文昼长小时（极夜 0、极昼 24、正常 0~24）。 */
    public static double dayLengthHours(double phiDeg, double deltaDeg) {
            double x = -Math.tan(Math.toRadians(phiDeg)) * Math.tan(Math.toRadians(deltaDeg));
            if (x >= 1.0) return 0.0;
            if (x <= -1.0) return 24.0;
            return 2.0 * Math.toDegrees(Math.acos(x)) / 15.0;
        }

    public record Vec3(double x, double y, double z) {
            public Vec3 normalize() {
                double n = Math.sqrt(x * x + y * y + z * z);
                return n < 1e-12 ? new Vec3(0, 1, 0) : new Vec3(x / n, y / n, z / n);
            }
            public Vec3 cross(Vec3 o) { return new Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x); }
            public Vec3 scale(double s) { return new Vec3(x * s, y * s, z * s); }
            public Vec3 add(Vec3 o) { return new Vec3(x + o.x, y + o.y, z + o.z); }
        }

        /** 通用天体方向向量（太阳/月亮/恒星统一公式，X 东 Y 上 Z 南，ω = −时角）。 */
    public static Vec3 celestialVector(double phiDeg, double declDeg, double hourAngleDeg) {
            double pr = Math.toRadians(phiDeg), dr = Math.toRadians(declDeg), w = Math.toRadians(-hourAngleDeg);
            Vec3 P = new Vec3(0.0, Math.sin(pr), -Math.cos(pr));
            Vec3 E = new Vec3(1.0, 0.0, 0.0);
            Vec3 U = E.cross(P); // (0, cosφ, sinφ)
            return U.scale(Math.cos(w)).add(E.scale(Math.sin(w))).scale(Math.cos(dr)).add(P.scale(Math.sin(dr))).normalize();
        }

    public static Vec3 sunVector(double phiDeg, double declDeg, double hourAngleDeg) {
            return celestialVector(phiDeg, declDeg, hourAngleDeg);
        }

        /** 从正北顺时针方位角：0 北 90 东 180 南 270 西。 */
    public static double azimuthDeg(Vec3 v) {
            double a = Math.toDegrees(Math.atan2(v.x, -v.z));
            return a < 0 ? a + 360.0 : a;
        }

        /** 太阳直射点对应的太阳赤经（连续小数 doy，恒星时计算用）。 */
    public static double solarRightAscensionDeg(double doyContinuous, double yearDays) {
            double lam = Math.toRadians(360.0 * ((doyContinuous % yearDays) / yearDays));
            double eps = Math.toRadians(OBLIQUITY_DEG);
            double ra = Math.toDegrees(Math.atan2(Math.sin(lam) * Math.cos(eps), Math.cos(lam)));
            return ra < 0 ? ra + 360.0 : ra;
        }

        /** 恒星方向向量：Hs_star = Hs_sun + (α_star − α_sun)。 */
    public static Vec3 starVector(double phiDeg, double raDeg, double decDeg, long timeOfDay, double x, double yearDays) {
            double hsSun = localHourAngleDeg(timeOfDay, x);
            double doy = (timeOfDay % (24000.0 * yearDays)) / 24000.0;
            if (doy < 0) doy += yearDays;
            double hsStar = hsSun + (raDeg - solarRightAscensionDeg(doy, yearDays));
            return celestialVector(phiDeg, decDeg, hsStar);
        }

        /** 计算玩家在该经度 x、纬度 φ 的「下一次当地日出」对应的 timeOfDay 目标值（本地睡觉跳时用）。 */
    private static double localSunAltAt(long tod, double x, double phiDeg, double yearDays) {
            double hs = localHourAngleDeg(tod, x, DEFAULT_LON_CYCLE);
            double doy = ((tod / 24000.0) % yearDays + yearDays) % yearDays;
            return solarAltitudeDeg(phiDeg, declinationDeg(doy, yearDays), hs);
        }

        /** 二分搜索从当前 timeOfDay 起，本地太阳高度角下一次穿越 0°（日出）的精确 timeOfDay。 */
    public static long nextLocalSunriseTimeOfDay(long currentTimeOfDay, double x, double phiDeg, double yearDays) {
        long step = 250L;
        long prevT = currentTimeOfDay - step;
        double prevAlt = localSunAltAt(prevT, x, phiDeg, yearDays);
        for (long dt = 0; dt <= 4 * 24000L; dt += step) {
            long curT = currentTimeOfDay + dt;
            double curAlt = localSunAltAt(curT, x, phiDeg, yearDays);
            if (prevAlt < 0.0 && curAlt >= 0.0) {
                long lo = prevT, hi = curT;
                for (int it = 0; it < 50; it++) {
                    long mid = (lo + hi) >>> 1;
                    if (mid == lo) break;
                    if (localSunAltAt(mid, x, phiDeg, yearDays) < 0.0) lo = mid; else hi = mid;
                }
                // 返回高度角恰 >= 0 的第一个整数 tick（保证 sunrise 已发生而非差半格）
                return hi;
            }
            prevT = curT;
            prevAlt = curAlt;
        }
        return currentTimeOfDay + 12000L;
    }
}
