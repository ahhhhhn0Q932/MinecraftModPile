package dev.geow.worldgen.climate;

import dev.geow.geo.*;
import dev.geow.worldgen.chunk.GeoHeightMath;

/**
 * Step 4 统一气候地理场（纯函数、零 MC 依赖，群系源 / HUD / 地图 / 气候类型 共用同一真源）：
 * - 温度 T：纬度锚点温度 + 大陆性季节年较差（距海衰减）+ 0.6℃/100m 海拔递减；
 * - 降水 P：移动气压带基准雨带 + 季风与季节雨型（东岸季风夏湿冬干 / 30~40° 副高西岸地中海夏干冬湿）+ 风轨迹海程水汽平流 + 地形雨影；
 * - 输出 12 类标准气候类型、雨季/旱季雨型标签与原版 50 群系 Key。
 */
public final class GeographyField {
    public record Sample(double lat, double h, double waterDepth, double relAlt, double slope,
                         double tSummer, double tWinter, double tMean, double tNow, double continentality,
                         double precipMm, double soilMoisture, double summerPrecipMm, double winterPrecipMm,
                         boolean summerWet, boolean winterWet, double windX, double windZ, String biomeKey, String climateType) {}

    public static final double SEA_LEVEL = 64.0;

    private static double pLF() { return dev.geow.world.GeoWorldContext.params().landFraction; }
    private static double pST() { return dev.geow.world.GeoWorldContext.params().plateStrength; }

    private static final int H_CACHE_CAP = 32768;
    private static final java.util.concurrent.ConcurrentHashMap<Long, Double> H_CACHE = new java.util.concurrent.ConcurrentHashMap<>();
    public static int[] layeredTable(net.minecraft.util.math.ChunkPos cp, long seed, int minY, int maxY, double landFraction, double strength) {
        return dev.geow.worldgen.chunk.GeoHeightMath.buildColumnHeightTable(cp, seed, minY, maxY, landFraction, strength);
    }

    public static double cachedHeight(double x, double z, long seed, double landFraction, double strength) {
        long qx = (long) Math.floor(x / 4.0), qz = (long) Math.floor(z / 4.0);
        long key = (qx * 341873128712L) ^ (qz * 132897987541L) ^ (Double.hashCode(landFraction + strength) * 31L);
        Double v = H_CACHE.get(key);
        if (v != null) return v;
        double h = GeoHeightMath.surfaceHeight(qx * 4.0, qz * 4.0, seed, dev.geow.world.GeoWorldContext.minYParam(),
                dev.geow.world.GeoWorldContext.maxYParam(), landFraction, strength);
        if (H_CACHE.size() > H_CACHE_CAP) H_CACHE.clear();
        H_CACHE.put(key, h);
        return h;
    }

    public static Sample sample(double bx, double bz, long seed, double cycleL, double spawnLat, double yearDays, double obliquity, double doy) {
        double zOff = (cycleL / (2.0 * Math.PI)) * Math.asin(Math.max(-1.0, Math.min(1.0, spawnLat / 90.0)));
        double lat = LatitudeMath.latitudeDeg(bz, cycleL, zOff);

        double lf = pLF(), st = pST();
        double h = cachedHeight(bx, bz, seed, lf, st);
        double hx = cachedHeight(bx + 8, bz, seed, lf, st);
        double hz = cachedHeight(bx, bz + 8, seed, lf, st);
        double slope = Math.max(Math.abs(hx - h), Math.abs(hz - h)) / 8.0;
        double waterDepth = Math.max(0.0, SEA_LEVEL - h);
        double relAlt = Math.max(0.0, h - SEA_LEVEL);

        // 1. 海陆性：8 方向向外探测距离海洋（h<64）的距离（上限 4000 格）
        double distToSea = distanceToSea(bx, bz, seed, 4000);
        double continentality = ClimateMath.continentality(distToSea);
        // 海岸邻近度：距海越近海洋性越强
        double oceanProximity = 1.0 - Math.min(1.0, distToSea / 1500.0);

        // 2. 风场（局地梯度 + 地转偏向风/经验风带）
        double gradX = (cachedHeight(bx + 32, bz, seed, lf, st)
                      - cachedHeight(bx - 32, bz, seed, lf, st)) / 64.0 * 16.0;
        double gradZ = (cachedHeight(bx, bz + 32, seed, lf, st)
                      - cachedHeight(bx, bz - 32, seed, lf, st)) / 64.0 * 16.0;
        double[] wind = WindMath.windVector(lat, doy, true, gradX, gradZ);

        // 3. 风轨迹水汽平流（逆着风吹来的方向回溯 5 步，累计海面水汽补给与陆地摩擦损失）
        double fetch = Math.max(0.55, computeOceanFetch(bx, bz, wind, seed)); // 大气环流背景水汽（海陆风场叠加基础水汽） // 0~1，风来自海洋比例

        // 4. 温度：纬度锚点 + 大陆性季节振幅 + 海拔递减（1格=16m，0.6℃/100m → 0.096℃/格）
        double absLat = Math.abs(lat);
        double baseT = ClimateMath.tempLatBase(absLat);
        double seasonSign = Math.cos(2.0 * Math.PI * (doy - 24.0) / yearDays) * (lat >= 0 ? 1.0 : -1.0); // 夏至正/冬至负
        double amp = (3.5 + 13.0 * continentality) * Math.min(1.0, absLat / 38.0); // 高纬年较差大、赤道年较差小
        double altitudeDrop = relAlt * 16.0 * (0.0065 / 1.0); // 0.65℃/100m 湿润绝热递减率
        double hemi = Math.tanh(lat / 15.0);
        double tMean = baseT - altitudeDrop + 0.8 * continentality; // 内陆均值略高（高原/内陆干热），海洋冷洋流调凉
        // 海洋性调温：沿海受海洋热容量缓冲，温度向纬度基准靠拢
        double tSummer = tMean + amp * seasonSignOfYear(24.0, yearDays, lat);
        double tWinter = tMean + amp * seasonSignOfYear(72.0, yearDays, lat);
        double tNow = tMean + amp * seasonSign;

        // 5. 降水：移动气压带基准 + 雨型（地中海/季风）+ 风海程水汽 + 地形雨影
        double shift = obliquity > 0 ? (5.7 * (obliquityDegDelta(doy, obliquity, yearDays) / 23.44)) : 5.7 * Math.sin(2 * Math.PI * doy / yearDays);
        double relEq = Math.abs(lat - shift);
        double dEq = relEq;
        double s = Math.sin(2.0 * Math.PI * (doy - 12.0) / yearDays) * (lat >= 0 ? 1.0 : -1.0); // 本地夏半年因子（夏正冬负）
        double subHiLat = 25.0 + shift;
        double dSub = Math.min(Math.abs(lat - subHiLat), Math.abs(lat + subHiLat));
        double relWest = Math.min(Math.abs(lat - (-50.0 + shift)), Math.abs(lat - (50.0 + shift)));
        double baseMm = relEq < 8.5 ? 1950.0 : dSub < 4.5 ? 130.0 : dSub < 8.0 ? 340.0 : relWest < 13.0 ? 980.0 : relEq < 32.0 ? 480.0 : 330.0;

        // 雨型（抛弃死板东西岸标签，改由「风向相对于地形的迎风坡/离岸流」决定）：计算海岸朝向（由本地海向梯度）与风的夹角
        double toSeaX = (cachedHeight(bx + 200, bz, seed, lf, st) < 64 ? 200 : 0) - (cachedHeight(bx - 200, bz, seed, lf, st) < 64 ? 200 : 0);
        double toSeaZ = (cachedHeight(bx, bz + 200, seed, lf, st) < 64 ? 200 : 0) - (cachedHeight(bx, bz - 200, seed, lf, st) < 64 ? 200 : 0);
        double tLen = Math.hypot(toSeaX, toSeaZ);
        double onshore = tLen > 1 ? (-(wind[0] * toSeaX + wind[1] * toSeaZ) / (Math.hypot(wind[0], wind[1]) * tLen + 1e-6)) : 0; // >0=风从海吹向陆（向岸风）
        boolean onshoreFlow = onshore > 0.2 && fetch > 0.45; // 地理解剖：风从海洋向岸吹（向岸风）的海岸带 // 夏季偏南/向岸海洋气流带来季风水汽
        boolean offshoreFlow = onshore < -0.25;

        double summerPrecip = baseMm, winterPrecip = baseMm; // 单位：月均 mm/月（夏半年均、冬半年均）
        if (absLat >= 8.0 && absLat <= 38.0 && (onshoreFlow || (tLen > 1 && fetch > 0.55 && Math.abs(onshore) < 0.35))) {
            // 季风型（夏季风海洋向岸风送来丰沛水汽）：夏湿冬干
            summerPrecip = 140.0 + 170.0 * fetch;
            winterPrecip = 14.0 + 16.0 * oceanProximity;
        } else if (absLat >= 24.0 && absLat <= 39.0 && dSub < 13.0) {
            // 地中海雨型（夏季副高控制干燥、冬季西风带南移带来锋面雨，位于非季风向岸风区）：夏干冬湿
            summerPrecip = 14.0 + 16.0 * oceanProximity;
            winterPrecip = 95.0 + 45.0 * fetch;
        } else if (absLat < 22.0) {
            // 热带 ITCZ 季节性移动
            double t = (s + 1.0) * 0.5;
            summerPrecip = absLat < 7.5 ? 158.0 : (60.0 + 105.0 * t);
            winterPrecip = absLat < 7.5 ? 145.0 : (14.0 + 60.0 * t);
        } else if (absLat > 40.0) {
            summerPrecip = baseMm / 12.0 * (0.75 + 0.4 * fetch);
            winterPrecip = baseMm / 12.0 * (0.75 + 0.4 * fetch);
        }
        double fetchFactor = (0.65 + 0.6 * fetch) * (1.0 - 0.28 * continentality);
        double anomaly = 1.0 + 0.32 * GeoHashes.fbm2(bx / 2600.0, bz / 2600.0, seed + 913L, 2)
                             + 0.25 * GeoHashes.fbm2(bx / 1400.0, bz / 1400.0, seed + 77L, 2);
        double upwindElev = upwindHeightMean(bx, bz, wind, seed);
        double shadow = ClimateMath.rainShadowFactor(upwindElev * 16.0, relAlt * 16.0);
        summerPrecip = Math.max(2.0, summerPrecip * fetchFactor * anomaly * shadow);
        winterPrecip = Math.max(1.5, winterPrecip * fetchFactor * anomaly * shadow);
        // 年降水量 mm/年 = 夏冬两半年均月雨量的平均 × 12（量纲严格统一）
        double annualPrecip = (summerPrecip + winterPrecip) * 0.5 * 12.0;
        if (continentality > 0.68 && dSub < 6.5) annualPrecip = Math.min(annualPrecip, 230.0);
        if (dEq < 7.0) annualPrecip = Math.max(annualPrecip, 1700.0); // 赤道辐合带多雨保底
        double precip = annualPrecip;
        double soil = Math.min(0.65, Math.max(0.05, precip / 1700.0 + 0.10 * fetch));

        boolean summerWet = summerPrecip > winterPrecip * 1.3;
        boolean winterWet = winterPrecip > summerPrecip * 1.3;
        summerPrecip = summerPrecip * 6.0; // Sample 输出夏半年总量 mm
        winterPrecip = winterPrecip * 6.0; // Sample 输出冬半年总量 mm

        String key = waterDepth > 0.5 ? oceanBiome(waterDepth, tNow)
                : BiomeClassifier50.classifyBiome(waterDepth, 0, relAlt, slope, tNow, tMean, precip, soil,
                        (absLat >= 5 && absLat <= 22 && precip > 950 && waterDepth <= 1.5 && oceanProximity > 0.35),
                        isRemoteIsland(bx, bz, h, hx, hz, seed),
                        (absLat > 58 && absLat < 70 && precip < 260));
        if (key.equals("mushroom_fields") && !isRemoteIsland(bx, bz, h, hx, hz, seed)) key = "plains";

        String ctype = BiomeClassifier50.climateType12(lat, tMean, precip, summerWet, winterWet);
        return new Sample(lat, h, waterDepth, relAlt, slope, tSummer, tWinter, tMean, tNow, continentality,
                precip, soil, summerPrecip, winterPrecip, summerWet, winterWet, wind[0], wind[1], key, ctype);
    }

    private static boolean coastOrOffshore(boolean offshoreFlow, double oceanProximity) {
        // 副高沿岸地中海在「离岸流为主（夏季下沉干热）或半内陆迎风弱」处出现
        return offshoreFlow || oceanProximity < 0.85;
    }

    private static double obliquityDegDelta(double doy, double obliquity, double yearDays) {
        return obliquity * Math.sin(2.0 * Math.PI * doy / yearDays);
    }

    private static double seasonSignOfYear(double targetDoy, double yearDays, double lat) {
        return Math.cos(2.0 * Math.PI * (targetDoy - 24.0) / yearDays) * (lat >= 0 ? 1.0 : -1.0);
    }

    private static String oceanBiome(double depth, double tC) {
        if (tC <= 0.5) return depth > 30 ? "deep_frozen_ocean" : "frozen_ocean";
        if (tC <= 6.0) return depth > 30 ? "deep_cold_ocean" : "cold_ocean";
        if (tC <= 14.0) return depth > 30 ? "deep_ocean" : "ocean";
        if (tC <= 22.0) return depth > 30 ? "deep_lukewarm_ocean" : "lukewarm_ocean";
        return depth > 30 ? "deep_lukewarm_ocean" : "warm_ocean";
    }

    private static boolean isRemoteIsland(double bx, double bz, double h, double hx, double hz, long seed) {
        if (h < 64.0 || h > 73.0 || Math.hypot(bx, bz) < 2500) return false;
        if (hx >= 64.0 && hz >= 64.0) return false;
        // 检查 4 个方向 180 格外是否全是海
        boolean allSea = true;
        for (int k = 1; k <= 4; k++) {
            int d = k * 45;
            if (cachedHeight(bx + d, bz, seed, pLF(), pST()) >= 64) allSea = false;
            if (cachedHeight(bx - d, bz, seed, pLF(), pST()) >= 64) allSea = false;
            if (cachedHeight(bx, bz + d, seed, pLF(), pST()) >= 64) allSea = false;
            if (cachedHeight(bx, bz - d, seed, pLF(), pST()) >= 64) allSea = false;
        }
        return allSea && h < 73;
    }

    private static double distanceToSea(double bx, double bz, long seed, double maxDist) {
        if (cachedHeight(bx, bz, seed, pLF(), pST()) < 64.0) return 0.0;
        double best = maxDist;
        for (int a = 0; a < 8; a++) {
            double ang = a * Math.PI / 4.0;
            double dx = Math.cos(ang), dz = Math.sin(ang);
            // 阶梯探测 64, 160, 320, 640, 1200, 2200, 4000
            double[] steps = {400, 1100, 2400, 4500};
            for (double d : steps) {
                if (cachedHeight(bx + dx * d, bz + dz * d, seed, pLF(), pST()) < 64.0) {
                    best = Math.min(best, d); break;
                }
            }
        }
        return best;
    }

    private static double computeOceanFetch(double bx, double bz, double[] windTo, long seed) {
        double wx = windTo[0], wz = windTo[1];
        double len = Math.hypot(wx, wz);
        if (len < 1e-6) return 0.4;
        wx /= len; wz /= len;
        double seaCount = 0, totalW = 0;
        double[] dists = {250, 650, 1400, 2600, 4200};
        for (int i = 0; i < dists.length; i++) {
            double d = dists[i];
            double hh = cachedHeight(bx - wx * d, bz - wz * d, seed, pLF(), pST());
            double w = 1.0 / (1.0 + i * 0.4);
            totalW += w;
            if (hh < 64.0) seaCount += w;
        }
        return seaCount / totalW;
    }

    private static double upwindHeightMean(double bx, double bz, double[] windTo, long seed) {
        double wx = windTo[0], wz = windTo[1];
        double len = Math.hypot(wx, wz);
        if (len < 1e-6) return 0;
        wx /= len; wz /= len;
        double sum = 0;
        for (double d : new double[]{120, 250, 450}) {
            double h = cachedHeight(bx - wx * d, bz - wz * d, seed, pLF(), pST());
            sum += Math.max(0, h - 64);
        }
        return sum / 3.0;
    }




}
