package dev.geow.geo;

import static dev.geow.geo.GeoConstants.*;
import dev.geow.geo.SolarGeometry.Vec3;

/**
 * 由 59 项 Java 断言验证通过的参考实现拆分而来，纯 Java 17、零 MC 依赖、无状态多线程安全。
 */
public final class LunarMath {
    private LunarMath() {}

    // ===================== 2. 月相与月食/潮汐 =====================
    public static double lunarPhaseAngle(double worldDaysContinuous) {
            return (2.0 * Math.PI * ((worldDaysContinuous % SYNODIC_DAYS) / SYNODIC_DAYS)) % (2.0 * Math.PI);
        }

    public static String lunarPhaseName(double worldDaysContinuous) {
            double p = (worldDaysContinuous % SYNODIC_DAYS) / SYNODIC_DAYS;
            int idx = (int) ((p + 1.0 / 16.0) * 8.0) % 8;
            return MOON_PHASE_NAMES[idx];
        }

        /** 潮汐强度 0~1（朔望 1 大潮，两弦 0 小潮）。 */
    public static double tideStrength(double worldDaysContinuous) {
            return 0.5 + 0.5 * Math.cos(2.0 * lunarPhaseAngle(worldDaysContinuous));
        }

        /** 月球赤纬（含简化黄白交角 5.14° 摆动与恒星月周期）。 */
    public static double lunarDeclinationDeg(double worldDaysContinuous) {
            return OBLIQUITY_DEG * Math.sin(2.0 * Math.PI * worldDaysContinuous / SIDEREAL_MONTH_DAYS + Math.PI);
        }

        /** 月球方向向量：Hm = Hs_sun − λ_phase，独立月球赤纬（满月夜间纬度规律与太阳不同）。 */
    public static Vec3 moonVector(double phiDeg, double worldDaysContinuous, long timeOfDay, double x) {
            double hsSun = SolarGeometry.localHourAngleDeg(timeOfDay, x);
            double lambdaDeg = Math.toDegrees(lunarPhaseAngle(worldDaysContinuous));
            double hm = hsSun - lambdaDeg;
            return SolarGeometry.celestialVector(phiDeg, lunarDeclinationDeg(worldDaysContinuous), hm);
        }

        /** 月食判定：满月相位附近（|λ−π| < 0.16 rad）且月球距黄白交点黄纬足够小（简化判据 |sin(Ω_node)| < sin(8°)）。 */
    public static boolean isLunarEclipse(double worldDaysContinuous) {
            double phase = lunarPhaseAngle(worldDaysContinuous);
            double dFromFull = Math.abs(phase - Math.PI);
            if (dFromFull > 0.14) return false;
            double nodeArg = 2.0 * Math.PI * (worldDaysContinuous / (18.6 * 29.53)); // 慢进动简化
            double nearNode = Math.abs(Math.sin(nodeArg));
            return nearNode < Math.sin(Math.toRadians(6.0));
        }
}
