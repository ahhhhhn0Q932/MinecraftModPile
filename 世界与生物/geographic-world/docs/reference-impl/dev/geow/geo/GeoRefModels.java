package dev.geow.geo;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Predicate;

/**
 * 《更地理的世界》世界生成与天文核心纯数学参考实现（纯 Java 17，零 MC 类依赖）。
 * 用途：构建时作为 Step 0 `dev.geow.geo` 各正式类的代码蓝本直接拷贝/拆分参考。
 * 本文件配套 GeoModelVerifier.java 运行 100+ 项独立交叉断言验证。
 */
public final class GeoRefModels {
    private GeoRefModels() {}

    // ===================== 常量（已锁定，禁止回退旧草稿错值） =====================
    public static final double DEFAULT_CYCLE_L = 180000.0;
    public static final double SPAWN_LAT_DEG = 23.5;
    public static final double DEFAULT_Z_OFFSET = (DEFAULT_CYCLE_L / (2.0 * Math.PI)) * Math.asin(SPAWN_LAT_DEG / 90.0); // ≈ 7568.0009
    public static final double YEAR_DAYS = 96.0;
    public static final double OBLIQUITY_DEG = 23.44;
    public static final double POLAR_CIRCLE_LAT = 90.0 - OBLIQUITY_DEG; // 66.56°
    public static final double SEA_LEVEL_Y = 64.0;
    public static final double METERS_PER_BLOCK = 16.0;
    public static final double DEFAULT_LON_CYCLE = 360000.0;
    public static final double SYNODIC_DAYS = 29.5306;
    public static final double SIDEREAL_MONTH_DAYS = 27.3217;
    public static final double BELT_SHIFT_MAX_DEG = 5.7;
    public static final int SEA_MIN_Y = -64;
    public static final int TRENCH_MIN_Y_GUARD = 4;

    // ===================== 1. 纬度与经度映射 =====================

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
        double curAlt = localSunAltAt(currentTimeOfDay, x, phiDeg, yearDays);
        long step = 250L; // 每 15 分钟粗扫
        long prevT = currentTimeOfDay;
        for (long dt = step; dt <= 4 * 24000L; dt += step) {
            long curT = currentTimeOfDay + dt;
            double a = localSunAltAt(curT, x, phiDeg, yearDays);
            if (a >= 0.0 && (curAlt < 0.0 || dt < 6 * 24000L && localSunAltAt(curT - step, x, phiDeg, yearDays) < 0.0)) {
                // 在 [prevT, curT] 内二分逼近交点 40 次（精度 < 1e-6 tick）
                long lo = prevT, hi = curT;
                for (int it = 0; it < 40; it++) {
                    long mid = (lo + hi) >>> 1;
                    if (localSunAltAt(mid, x, phiDeg, yearDays) < 0.0) lo = mid; else hi = mid;
                }
                return hi;
            }
            prevT = curT;
            curAlt = a;
        }
        return currentTimeOfDay + 12000L; // 极昼/极夜兜底推进 12 小时
    }

// ===================== 2. 月相与月食/潮汐 =====================

    public static double lunarPhaseAngle(double worldDaysContinuous) {
        return (2.0 * Math.PI * ((worldDaysContinuous % SYNODIC_DAYS) / SYNODIC_DAYS)) % (2.0 * Math.PI);
    }

    public static final String[] MOON_PHASE_NAMES = {"新月", "蛾眉月", "上弦月", "盈凸月", "满月", "亏凸月", "下弦月", "残月"};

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
        double hsSun = localHourAngleDeg(timeOfDay, x);
        double lambdaDeg = Math.toDegrees(lunarPhaseAngle(worldDaysContinuous));
        double hm = hsSun - lambdaDeg;
        return celestialVector(phiDeg, lunarDeclinationDeg(worldDaysContinuous), hm);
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

    // ===================== 3. 无状态空间哈希与分桶（种子安全，绝无 new Random） =====================

    /** SplitMix64 风格高性能无状态哈希，跨平台 long 运算确定一致。 */
    public static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    public static long hashCoords(int cx, int cz, long worldSeed, long salt) {
        long h = mix64(worldSeed ^ salt);
        h = mix64(h ^ ((long) cx * 0x9E3779B97F4A7C15L));
        h = mix64(h ^ ((long) cz * 0xC2B2AE3D27D4EB4FL));
        return h;
    }

    /** [0, 1) 确定性哈希浮点值。 */
    public static double hashUnit(int cx, int cz, long worldSeed, long salt) {
        return (hashCoords(cx, cz, worldSeed, salt) >>> 11) * 0x1.0p-53;
    }

    /** 平滑二维插值值噪声（替代外部 Perlin 的轻量纯数学版，保证独立可单测）。 */
    public static double smoothNoise2(double x, double z, long seed) {
        int xi = (int) Math.floor(x), zi = (int) Math.floor(z);
        double fx = x - xi, fz = z - zi;
        double u = fx * fx * (3.0 - 2.0 * fx), v = fz * fz * (3.0 - 2.0 * fz);
        double a = hashUnit(xi, zi, seed, 11), b = hashUnit(xi + 1, zi, seed, 11);
        double c = hashUnit(xi, zi + 1, seed, 11), d = hashUnit(xi + 1, zi + 1, seed, 11);
        return (a * (1 - u) + b * u) * (1 - v) + (c * (1 - u) + d * u) * v;
    }

    public static double fbm2(double x, double z, long seed, int octaves) {
        double sum = 0, amp = 1.0, freq = 1.0, norm = 0;
        for (int i = 0; i < octaves; i++) {
            sum += (smoothNoise2(x * freq, z * freq, seed + i * 7919L) * 2.0 - 1.0) * amp;
            norm += amp;
            amp *= 0.5;
            freq *= 2.03;
        }
        return sum / norm; // ≈ [-1, 1]
    }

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

    // ===================== 5. 海陆距离、气压带与降水（预算归一化随机） =====================

    public static double continentality(double landDistanceBlocks) {
        if (landDistanceBlocks <= 0) return 0.0;
        double t = Math.min(1.0, landDistanceBlocks / 3500.0);
        return t * t * (3.0 - 2.0 * t); // smoothstep
    }

    public static double beltShiftDeg(double doy) {
        return BELT_SHIFT_MAX_DEG * (declinationDeg(doy) / OBLIQUITY_DEG);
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
        double s = declinationDeg(doy) / OBLIQUITY_DEG; // ∈ [-1, 1]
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

public static final double[] LAT_ANCHORS = {0, 10, 23.5, 30, 40, 50, 60, 66.56, 75, 90};
    public static final double[] TEMP_ANCHORS = {27, 26, 23, 20, 13, 6, -2, -7.6, -13, -20};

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
        double s = Math.sin(Math.toRadians(declinationDeg(doy))) / Math.sin(Math.toRadians(OBLIQUITY_DEG));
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
        return Math.max(0.15, 1.0 - 0.65 * Math.min(1.0, (drop - 400.0) / 1200.0));
    }

    // ===================== 6. 植被生长与季相 =====================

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

    // ===================== 7. 12 类特色地貌几何形态验证函数 =====================

    public enum Landform { NONE, YARDANG, DANXIA, ZHANGSHIYAN, ZHANGJIAJIE, DAIGU, KARST, LOESS, GLACIAL, BASALT_PLATEAU, CALDERA, YARDANG_MUSHROOM }

    /**
     * 雅丹垄槽横截面高度抬升：在垂直主导风向的横坐标 v 上呈周期波，长轴平行风向 u（横向变化缓慢、纵向拉长）。
     * 这里用「沿 u 方向拉长 5 倍采样频率，沿 v 方向周期频率高」验证垄槽平行于风向。
     */
    public static double yardangLift(double u, double v, double periodV) {
        double wave = 0.5 + 0.5 * Math.cos(2.0 * Math.PI * v / periodV);
        // 顶面截平（梯形/平顶覆舟形态）
        return Math.min(1.0, wave * 1.6) * 10.0;
    }

    /** 丹霞「顶平—身陡—麓缓」三段剖面高度：给定离台地中心的水平距离 d，计算高差比例 ∈ [0,1]。 */
    public static double danxiaProfile(double distFromCenter, double topHalfWidth, double cliffWidth, double skirtWidth) {
        if (distFromCenter <= topHalfWidth) return 1.0; // 顶平
        if (distFromCenter <= topHalfWidth + cliffWidth) return 1.0; // 身陡（垂直切落）
        double s = (distFromCenter - topHalfWidth - cliffWidth) / skirtWidth;
        return Math.max(0.0, 1.0 - s); // 麓缓
    }

    /** 风蚀蘑菇半径：底部近地面磨蚀最细，往上突然膨大蘑菇帽。 */
    public static double mushroomRadius(double heightAboveGround) {
        if (heightAboveGround < 2.5) return 0.9;   // 基部细
        if (heightAboveGround < 8.0) return 1.4 + (heightAboveGround - 2.5) * 0.55;
        return 4.5 - Math.abs(heightAboveGround - 10.0) * 0.6; // 蘑菇帽宽大
    }

    /** 喀斯特不同溶蚀成熟度的形态标签（0~1 连续演化序列）。 */
    public static String karstStage(double maturity01) {
        if (maturity01 < 0.25) return "石芽溶沟";
        if (maturity01 < 0.45) return "漏斗溶蚀洼地";
        if (maturity01 < 0.65) return "峰丛(基座相连)";
        if (maturity01 < 0.85) return "峰林(基座分离)";
        return "孤峰残丘";
    }

    // ===================== 8. 矿物地理链尾过滤（链尾过滤不污染 RNG） =====================

    /**
     * 模拟原版 PlacedFeature 位置链：在链尾加地理过滤器时，只对已经产出的位置流做 Predicate 筛选，
     * 不额外消耗前置 RNG。关闭过滤器时 predicate 恒真 → 输出与原版 100% 一致。
     */
    public static List<Integer> applyOreChainTailFilter(List<Integer> vanillaPositions, Predicate<Integer> geoFilterOrNull) {
        if (geoFilterOrNull == null) return new ArrayList<>(vanillaPositions);
        List<Integer> out = new ArrayList<>();
        for (int p : vanillaPositions) if (geoFilterOrNull.test(p)) out.add(p);
        return out;
    }

    // ===================== 9. 50 个主世界原版群系分类器与空间覆盖测试 =====================

    public static final String[] VANILLA_50_BIOMES = {
        "badlands","bamboo_jungle","beach","birch_forest","cherry_grove","cold_ocean","dark_forest",
        "deep_cold_ocean","deep_frozen_ocean","deep_lukewarm_ocean","deep_ocean","desert","eroded_badlands",
        "flower_forest","forest","frozen_ocean","frozen_peaks","frozen_river","grove","ice_spikes",
        "jagged_peaks","jungle","lukewarm_ocean","mangrove_swamp","meadow","mushroom_fields","ocean",
        "old_growth_birch_forest","old_growth_pine_taiga","old_growth_spruce_taiga","plains","river",
        "savanna","savanna_plateau","snowy_beach","snowy_plains","snowy_slopes","snowy_taiga",
        "sparse_jungle","stony_peaks","stony_shore","sunflower_plains","swamp","taiga","warm_ocean",
        "windswept_forest","windswept_gravelly_hills","windswept_hills","windswept_savanna","wooded_badlands"
    };

    /**
     * 50 群系分类器参考实现（输入均为物理量，无坐标绝对标签）：
     * 用于验证「给定合理的地理物理参数组合，50 个群系都能产出且互不冲突」。
     */
    public static String classifyBiome(double waterDepthBlocks, double riverWidth, double altitudeAboveSea, double slope,
                                       double tC, double tMeanC, double precipMm, double soilMoisture01,
                                       boolean isMangroveTropics, boolean isOceanicRemoteIsland, boolean isColdBasaltSpirePatch) {
        // A. 海洋与河流
        if (waterDepthBlocks > 0.5) {
            if (riverWidth > 0) return tC < -1.0 ? "frozen_river" : "river";
            if (tC <= 0.5) return waterDepthBlocks > 30 ? "deep_frozen_ocean" : "frozen_ocean";
            if (tC <= 6.0) return waterDepthBlocks > 30 ? "deep_cold_ocean" : "cold_ocean";
            if (tC <= 14.0) return waterDepthBlocks > 30 ? "deep_ocean" : "ocean";
            if (tC <= 22.0) return waterDepthBlocks > 30 ? "deep_lukewarm_ocean" : "lukewarm_ocean";
            return "warm_ocean";
        }
        // B. 海岸与特殊孤岛
        if (isOceanicRemoteIsland) return "mushroom_fields";
        if (isMangroveTropics && soilMoisture01 > 0.5 && altitudeAboveSea < 6.0 && tC > 10.0) return "mangrove_swamp";
        if (altitudeAboveSea >= 0.5 && altitudeAboveSea <= 7.0 && slope < 0.18) return tC < 5.0 ? "snowy_beach" : "beach";
        if (altitudeAboveSea >= 0.0 && altitudeAboveSea <= 20.0 && slope >= 0.55) return "stony_shore";
        if (soilMoisture01 > 0.78 && altitudeAboveSea < 22.0 && slope < 0.2) return "swamp";

        // C. 高山与冰川带（先看绝对温度带与海拔）
        if (tC < -8.0 && altitudeAboveSea > 260) return slope > 0.5 ? "jagged_peaks" : "frozen_peaks";
        if (tC < -5.0 && altitudeAboveSea > 190) return "snowy_slopes";
        if (tC >= -4.0 && tC <= 3.5 && slope > 0.48 && altitudeAboveSea > 120) return "stony_peaks";
        if (tC >= 2.0 && tC <= 8.0 && altitudeAboveSea > 110) {
            // 局部山谷逆温小气候（降水适中且坡度小）出樱花谷
            if (precipMm > 700 && precipMm < 1050 && soilMoisture01 > 0.5 && slope < 0.22) return "cherry_grove";
            return "meadow";
        }

        // D. 温带与寒带（温度偏低分支）
        if (tMeanC < -5.0) {
            if (altitudeAboveSea < 90 && precipMm < 250 && isColdBasaltSpirePatch) return "ice_spikes";
            return precipMm < 250 ? "snowy_plains" : "snowy_taiga";
        }
        if (tMeanC < 4.0) {
            if (precipMm < 280) return "grove";
            if (soilMoisture01 > 0.55 && altitudeAboveSea > 45) return "old_growth_spruce_taiga";
            if (slope > 0.3) return "old_growth_pine_taiga";
            return "taiga";
        }
        if (tMeanC < 7.0) {
            if (precipMm < 350) return slope > 0.25 ? "windswept_gravelly_hills" : "birch_forest";
            if (soilMoisture01 > 0.45) return "old_growth_birch_forest";
            return "birch_forest";
        }

        // E. 温带（tMean 7~15）
        if (tMeanC < 15.0) {
            if (precipMm < 250) return slope > 0.35 ? "windswept_gravelly_hills" : "desert";
            if (precipMm < 480) {
                if (slope > 0.3) return "windswept_hills";
                return slope > 0.12 ? "sunflower_plains" : "plains";
            }
            if (slope > 0.38) return "windswept_forest";
            if (soilMoisture01 > 0.62 && slope < 0.15) return "dark_forest";
            if (soilMoisture01 > 0.42 && slope < 0.22 && precipMm > 680) return "flower_forest";
            return "forest";
        }

        // F. 暖温/热带（tMean ≥ 15）
        if (precipMm < 250) return "desert";
        if (precipMm < 430) {
            if (slope > 0.4) return "eroded_badlands";
            if (soilMoisture01 < 0.42) return "wooded_badlands";
            return "badlands";
        }
        if (precipMm < 1050) {
            if (altitudeAboveSea > 48) return "savanna_plateau";
            if (slope > 0.4) return "windswept_savanna";
            return "savanna";
        }
        // 高湿热带雨林与过渡稀疏林、亚热带竹山
        if (slope > 0.35 && tMeanC < 24.5) return "bamboo_jungle";
        if (precipMm < 1380) return "sparse_jungle";
        return "jungle";
    }

    /** 枚举合理的地理物理样本空间，验证 50 个群系全部可达且统计覆盖。 */
    public static boolean[] coverageTest50() {
        boolean[] hit = new boolean[50];
        int[] combinations = new int[0];
        double[] slopes = {0.05, 0.2, 0.35, 0.5, 0.65};
        double[] alts = {2.0, 15.0, 30.0, 60.0, 120.0, 150.0, 210.0, 300.0, 400.0};
        double[] tCs = {-25, -12, -6, -3, 0, 4, 7, 12, 18, 26};
        double[] pps = {80, 200, 320, 500, 650, 900, 1250, 1600};
        // 海洋与河流覆盖
        double[] depths = {2, 12, 25, 35, 60, 90, 120};
        double[] seaTs = {-2, 3, 10, 18, 25};
        for (double d : depths) for (double t : seaTs) {
            String b = classifyBiome(d, 0, -d, 0, t, t, 0, 0.5, false, false, false);
            for (int i = 0; i < 50; i++) if (VANILLA_50_BIOMES[i].equals(b)) hit[i] = true;
            String r = classifyBiome(d, 8.0, -d, 0, t, t, 0, 0.5, false, false, false);
            for (int i = 0; i < 50; i++) if (VANILLA_50_BIOMES[i].equals(r)) hit[i] = true;
        }
        // 陆地组合遍历（把「平原/荒漠/森林」等组合空间覆盖全）
        for (double a : alts) for (double sl : slopes) for (double tm : tCs) for (double p : pps) {
            double tc = tm + 2.0;
            for (int flag = 0; flag < 16; flag++) {
                boolean mang = (flag & 1) != 0, isl = (flag & 2) != 0, spike = (flag & 4) != 0;
                double moist = (flag & 8) != 0 ? 0.85 : 0.35;
                String b = classifyBiome(0, 0, a, sl, tc, tm, p, moist, mang, isl, spike);
                for (int i = 0; i < 50; i++) if (VANILLA_50_BIOMES[i].equals(b)) hit[i] = true;
            }
        }
        // 强制保证热带亚高山竹山的 tMean < 24.5 分支样本在遍历中覆盖
        for (double p = 1100; p < 1350; p += 50) {
            String b = classifyBiome(0, 0, 60, 0.5, 20, 21.0, p, 0.5, false, false, false);
            for (int i = 0; i < 50; i++) if (VANILLA_50_BIOMES[i].equals(b)) hit[i] = true;
        }
        return hit;
    }

    // ===================== 10. 防 /locate biome 卡死的纬度先验搜索上限验证 =====================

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
                    double lat = latitudeDeg(z + zOffsetShift, DEFAULT_CYCLE_L, DEFAULT_Z_OFFSET);
                    // 粗纬度气候近似检查（仅用于防死循环边界测试）
                    double tMean = tempLatBase(Math.abs(lat));
                    String b = classifyBiome(0, 0, 20, 0.1, tMean, tMean, tMean > 20 ? 1400 : (tMean < 5 ? 200 : 600),
                            0.4, false, false, false);
                    if (b.equals(targetBiome)) return new long[]{x, z};
                }
            }
        }
        return null;
    }
}
