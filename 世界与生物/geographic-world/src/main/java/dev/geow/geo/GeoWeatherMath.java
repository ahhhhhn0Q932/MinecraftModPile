package dev.geow.geo;

/**
 * 地理化降水频率模型（纯 Java、无状态、多线程安全）：
 * 原版全局下雨只是一个「降水天气窗口」节拍，具体某格在当前天气窗口里下不下雨，由当地纬度、气候雨型与季节决定：
 * - 赤道低压带全年高频降水（窗口内几乎必下）；热带萨瓦纳湿季(夏)多雨、干季(冬)极少；
 * - 副热带/荒漠常年干旱（仅极低概率偶发阵雨）；地中海气候冬湿夏干（冬季窗口内常下、夏季几乎不下）；
 * - 季风区夏季暴雨连绵、冬季干冷少雨；温带海洋性全年温和多雨、温带大陆性春秋多夏雨次之冬季雪少；
 * - 寒带与高山雪线：温度 < 0.8℃ 时下的是雪（SNOW），否则雨（RAIN）。
 */
public final class GeoWeatherMath {
    private GeoWeatherMath() {}

    public record WeatherState(boolean raining, boolean snow, double wetness, double localTempC) {}

    /**
     * 计算某列当前是否下雨/下雪。
     * @param tod 单调 world timeOfDay（不 %24000）
     * @param x 世界 X
     * @param z 世界 Z
     * @param rainTime 原版当前雨计时（作为全局雨窗口状态参考：原版晴天时绝大多数地方不主动开雨，但若赤道强雨区在晴天窗口也有季风对流阵雨）
     * @param isGlobalRaining 原版世界当前是否正在下雨/雷暴
     */
    public static WeatherState evaluate(double tod, int x, int z, long seed, double cycleL, double spawnLat,
                                        double yearDays, double obliquity, boolean isGlobalRaining, boolean isThunder) {
        double zOff = (cycleL / (2 * Math.PI)) * Math.asin(Math.max(-1, Math.min(1, spawnLat / 90)));
        double lat = LatitudeMath.latitudeDeg(z, cycleL, zOff);
        double doy = (Math.floor(tod / 24000.0) % yearDays + yearDays) % yearDays;
        double timeOfDayFrac = ((tod % 24000.0) + 24000.0) % 24000.0 / 24000.0;

        // 降水窗口编号：以 24000 tick（一天）为粗窗口，加半天（12000 tick）细窗口，使同一天内可有干湿交替
        long window = (long) Math.floor(tod / 6000.0); // 每 6 小时（0.25 天）评估一次降水持续性
        double localLat = Math.abs(lat - 5.7 * Math.sin(2 * Math.PI * doy / yearDays)); // 距赤道低压带的纬度偏移
        double shift = 5.7 * Math.sin(2 * Math.PI * doy / yearDays);
        double dEq = Math.abs(lat - shift);
        double dSub = Math.min(Math.abs(lat - (25.0 + shift)), Math.abs(lat + (25.0 + shift)));
        // 本地夏半年因子 s ∈ [-1,1]
        double s = Math.sin(2 * Math.PI * (doy - 12) / yearDays) * (lat >= 0 ? 1.0 : -1.0);
        // 海岸邻近度（用低频噪声近似海陆差异，纯函数不依赖地形高度采样，保证速度）
        double coast = 0.5 + 0.5 * GeoHashes.fbm2(x / 2800.0, z / 2800.0, seed + 51L, 2);

        double wetProb;
        if (dEq < 8.0) {
            // 赤道：全年多雨，午后对流阵雨多
            double afternoon = (timeOfDayFrac > 0.35 && timeOfDayFrac < 0.65) ? 1.0 : 0.65;
            wetProb = 0.78 * afternoon;
        } else if (dSub < 8.0) {
            // 副高带：干旱，冬季湿边缘略高；内部深大陆降水极少
            double base = 0.04 + 0.12 * coast;
            // 若纬度偏副高北缘（30~38°）且为冬季 → 地中海冬湿
            if (Math.abs(lat) > 26 && Math.abs(lat) < 39 && s < -0.1 && coast > 0.45) {
                wetProb = 0.52; // 地中海冬季湿
            } else if (Math.abs(lat) > 26 && Math.abs(lat) < 39 && s > 0.1 && coast > 0.45) {
                wetProb = 0.03; // 地中海夏季干
            } else {
                wetProb = base;
            }
        } else if (Math.abs(lat) < 24.0) {
            // 热带季风/萨瓦纳：夏雨冬干
            double t = (s + 1.0) * 0.5;
            wetProb = 0.12 + 0.68 * t * (0.6 + 0.5 * coast);
        } else if (Math.abs(lat) < 56.0) {
            // 温带：海洋性全年多，季风/大陆性夏雨冬雪少雨
            if (coast > 0.62) wetProb = 0.52;
            else {
                double t = (s + 1.0) * 0.5;
                wetProb = 0.16 + 0.38 * t;
            }
        } else {
            // 亚寒带/极地：干燥雪季为主，夏季偶雪
            wetProb = 0.24;
        }

        // 确定性窗口哈希（同一地区 16×16 格内一致，跨窗口平滑概率）：用当前窗口做随机门控
        double winRand = GeoHashes.hashUnit(x / 32, z / 32, seed + window * 7919L, 303);
        boolean active = winRand < wetProb;

        // 全局天气窗口修正：原版下雨时，湿润区下雨概率叠加（确保跟随全局雨有氛围），晴天时只保留局部湿润区的自循环降雨
        if (isGlobalRaining) {
            active = active || (winRand < wetProb + 0.35 * Math.min(1.0, wetProb * 2));
        }

        // 温度估计（纬度 + 季节 + 海拔近似）决定是否下雪
        double baseT = ClimateMath.tempLatBase(Math.abs(lat));
        double amp = 10.0 * Math.min(1.0, Math.abs(lat) / 38.0);
        double tC = baseT + amp * s; // s 夏正：北半球夏季升温、冬季降温
        boolean snow = tC < 0.8;
        return new WeatherState(active, snow, wetProb, tC);
    }
}
