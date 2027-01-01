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

    public static Sample sample(double bx, double bz, long seed, double cycleL, double spawnLat, double yearDays, double obliquity, double doy) {
        double zOff = (cycleL / (2.0 * Math.PI)) * Math.asin(Math.max(-1.0, Math.min(1.0, spawnLat / 90.0)));
        double lat = LatitudeMath.latitudeDeg(bz, cycleL, zOff);

        double h = GeoHeightMath.surfaceHeight(bx, bz, seed, -64.0, 636.0, 0.45);
        double hx = GeoHeightMath.surfaceHeight(bx + 8, bz, seed, -64.0, 636.0, 0.45);
        double hz = GeoHeightMath.surfaceHeight(bx, bz + 8, seed, -64.0, 636.0, 0.45);
        double slope = Math.max(Math.abs(hx - h), Math.abs(hz - h)) / 8.0;
        double waterDepth = Math.max(0.0, SEA_LEVEL - h);
        double relAlt = Math.max(0.0, h - SEA_LEVEL);

        // 1. 海陆性：8 方向向外探测距离海洋（h<64）的距离（上限 4000 格）
        double distToSea = distanceToSea(bx, bz, seed, 4000);
        double continentality = ClimateMath.continentality(distToSea);
        // 海岸邻近度：距海越近海洋性越强
        double oceanProximity = 1.0 - Math.min(1.0, distToSea / 1500.0);

        // 2. 风场（局地梯度 + 地转偏向风/经验风带）
        double gradX = (GeoHeightMath.surfaceHeight(bx + 32, bz, seed, -64, 636, 0.45)
                      - GeoHeightMath.surfaceHeight(bx - 32, bz, seed, -64, 636, 0.45)) / 64.0 * 16.0;
        double gradZ = (GeoHeightMath.surfaceHeight(bx, bz + 32, seed, -64, 636, 0.45)
                      - GeoHeightMath.surfaceHeight(bx, bz - 32, seed, -64, 636, 0.45)) / 64.0 * 16.0;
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
        double subHiLat = 25.0 + shift;
        double dSub = Math.min(Math.abs(lat - subHiLat), Math.abs(lat + subHiLat));
        double relWest = Math.min(Math.abs(lat - (-50.0 + shift)), Math.abs(lat - (50.0 + shift)));
        double baseMm = relEq < 8.5 ? 1950.0 : dSub < 4.5 ? 130.0 : dSub < 8.0 ? 340.0 : relWest < 13.0 ? 980.0 : relEq < 32.0 ? 480.0 : 330.0;

        // 雨型：副高控制带（lat 25~38）偏大陆西岸→地中海（夏干冬湿）；东岸→季风（夏湿冬干）
        boolean westSide = westSideCoast(bx, bz, seed);
        boolean eastSide = eastSideCoast(bx, bz, seed);
        double s = Math.sin(2.0 * Math.PI * doy / yearDays) * (lat >= 0 ? 1.0 : -1.0); // 本地夏半年正
        double summerPrecip = baseMm, winterPrecip = baseMm;
        if (absLat >= 24.0 && absLat <= 39.0 && westSide) {
            // 地中海型：夏季副高控制干、冬季西风带南移湿
            summerPrecip = 130.0 + 120.0 * oceanProximity;
            winterPrecip = 980.0 + 180.0 * oceanProximity;
        } else if (absLat >= 8.0 && absLat <= 38.0 && eastSide) {
            // 季风型：夏季来自海洋季风水汽丰沛、冬季干冷
            summerPrecip = 1150.0 + 1100.0 * fetch;
            winterPrecip = 140.0 + 160.0 * oceanProximity;
        } else if (absLat < 22.0) {
            // 热带辐合带季节性北/南移：赤道全年多雨；10°~22° 夏雨冬干（萨瓦纳）
            double bandPull = (lat >= 0 ? 1 : -1) * s * 9.0;
            double proxToItcz = Math.abs(lat - (bandPull + shift * 0.5));
            double wetness = proxToItcz < 8.0 ? 1.0 : Math.max(0.15, 1.0 - (proxToItcz - 8.0) / 16.0);
            summerPrecip = (absLat < 7.0 ? 1900.0 : 1450.0 * wetness + 120.0) * (0.65 + 0.7 * fetch);
            winterPrecip = (absLat < 7.0 ? 1650.0 : 140.0 + 400.0 * (1.0 - wetness)) * (0.65 + 0.7 * fetch);
        } else if (absLat > 40.0) {
            // 温带/寒带西风降水与海陆位置强相关
            summerPrecip = baseMm * (0.45 + 0.95 * fetch);
            winterPrecip = baseMm * (0.45 + 0.95 * fetch);
        }
        // 风轨迹与大陆内部干旱衰减
        double fetchFactor = (0.65 + 0.65 * fetch) * (1.0 - 0.25 * continentality);
        double anomaly = 1.0 + 0.35 * GeoHashes.fbm2(bx / 2600.0, bz / 2600.0, seed + 913L, 2)
                             + 0.28 * GeoHashes.fbm2(bx / 1400.0, bz / 1400.0, seed + 77L, 2);
        // 地形雨影：逆风方向平均山脊高于本处时降水下降
        double upwindElev = upwindHeightMean(bx, bz, wind, seed);
        double shadow = ClimateMath.rainShadowFactor(upwindElev * 16.0, relAlt * 16.0);
        summerPrecip = Math.max(30.0, summerPrecip * fetchFactor * anomaly * shadow * 0.5);
        winterPrecip = Math.max(20.0, winterPrecip * fetchFactor * anomaly * shadow * 0.5);
        double precip = (summerPrecip + winterPrecip) * 0.5;
        // 深内陆副高核心强制干旱上限
        if (continentality > 0.65 && dSub < 7.0) precip = Math.min(precip, 220.0);
        if (Math.abs(lat - shift) < 7.5) precip = Math.max(precip, 1650.0); // 赤道辐合带核心多雨保底
        double soil = Math.min(0.65, Math.max(0.05, precip / 1700.0 + 0.12 * fetch));

        // 季节雨型标志（供地中海/季风判断）
        boolean summerWet = summerPrecip > winterPrecip * 1.25;
        boolean winterWet = winterPrecip > summerPrecip * 1.25;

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
            if (GeoHeightMath.surfaceHeight(bx + d, bz, seed, -64, 636, 0.45) >= 64) allSea = false;
            if (GeoHeightMath.surfaceHeight(bx - d, bz, seed, -64, 636, 0.45) >= 64) allSea = false;
            if (GeoHeightMath.surfaceHeight(bx, bz + d, seed, -64, 636, 0.45) >= 64) allSea = false;
            if (GeoHeightMath.surfaceHeight(bx, bz - d, seed, -64, 636, 0.45) >= 64) allSea = false;
        }
        return allSea && h < 73;
    }

    private static double distanceToSea(double bx, double bz, long seed, double maxDist) {
        if (GeoHeightMath.surfaceHeight(bx, bz, seed, -64, 636, 0.45) < 64.0) return 0.0;
        double best = maxDist;
        for (int a = 0; a < 4; a++) {
            double ang = a * Math.PI / 2.0;
            double dx = Math.cos(ang), dz = Math.sin(ang);
            // 阶梯探测 64, 160, 320, 640, 1200, 2200, 4000
            double[] steps = {400, 1100, 2400, 4500};
            for (double d : steps) {
                if (GeoHeightMath.surfaceHeight(bx + dx * d, bz + dz * d, seed, -64, 636, 0.45) < 64.0) {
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
            double hh = GeoHeightMath.surfaceHeight(bx - wx * d, bz - wz * d, seed, -64, 636, 0.45);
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
            double h = GeoHeightMath.surfaceHeight(bx - wx * d, bz - wz * d, seed, -64, 636, 0.45);
            sum += Math.max(0, h - 64);
        }
        return sum / 3.0;
    }

    private static boolean westSideCoast(double bx, double bz, long seed) {
        boolean westSea = GeoHeightMath.surfaceHeight(bx - 600, bz, seed, -64, 636, 0.45) < 64;
        boolean eastLand = GeoHeightMath.surfaceHeight(bx + 600, bz, seed, -64, 636, 0.45) >= 64;
        return westSea && eastLand;
    }

    private static boolean eastSideCoast(double bx, double bz, long seed) {
        boolean eastSea = GeoHeightMath.surfaceHeight(bx + 600, bz, seed, -64, 636, 0.45) < 64;
        boolean westLand = GeoHeightMath.surfaceHeight(bx - 600, bz, seed, -64, 636, 0.45) >= 64;
        return eastSea && westLand;
    }

    private static boolean isWestSide(double bx, double bz, long seed, double fetch) {
        // 相对风来向：盛行西风（风向东吹，风来自西）时西侧面朝大洋→地中海
        // 用更简单几何判据：向东探测更深处大洋、向西探测为陆地（本列处于大陆西海岸）
        double westDepth = -GeoHeightMath.surfaceHeight(bx - 350, bz, seed, -64, 636, 0.45);
        double eastDepth = -GeoHeightMath.surfaceHeight(bx + 350, bz, seed, -64, 636, 0.45);
        return westDepth < 60 && eastDepth > westDepth;
    }

    private static boolean isEastSide(double bx, double bz, long seed, double fetch) {
        boolean eastSea = GeoHeightMath.surfaceHeight(bx + 350, bz, seed, -64, 636, 0.45) < 64;
        boolean westSea = GeoHeightMath.surfaceHeight(bx - 350, bz, seed, -64, 636, 0.45) < 64;
        return eastSea && !westSea;
    }
}
