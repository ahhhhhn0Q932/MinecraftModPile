package dev.geow.geo;

/**
 * 开档设置页「自然带缩略预览图」纯计算模型（与正式生成的纬度公式同源）。
 * 约定方向严格上北下南：
 * - 第 0 行（图片最上方）= 北纬 +maxNorthLatDeg（默认 +85°N，北极冰原）；
 * - 中间偏下 = 0° 赤道（赤道多雨雨林带）；
 * - 最下面 = minSouthLatDeg（默认 -60°S，南半球温带/寒带）。
 * 海陆形态使用低频平滑大陆场，不随纬度周期重复（符合「纬度循环但海陆不重复」原则）。
 */
public final class PreviewClimateMap {
    private PreviewClimateMap() {}

    public static final int W = 144;
    public static final int H = 84;

    public static final double MAX_NORTH_LAT = 85.0;
    public static final double MIN_SOUTH_LAT = -60.0;

    /** 颜色常量 */
    public static final int C_ICE = 0xFFEDF4FA;       // 冰原/雪原
    public static final int C_TUNDRA = 0xFF9DB0A0;     // 苔原
    public static final int C_TAIGA = 0xFF2F6148;      // 针叶林
    public static final int C_FOREST = 0xFF4D8B4C;     // 温带森林
    public static final int C_PLAINS = 0xFFA5B962;     // 草原
    public static final int C_SAVANNA = 0xFFC4B458;    // 稀树草原/干草原
    public static final int C_DESERT = 0xFFE0BE72;     // 荒漠
    public static final int C_JUNGLE = 0xFF1F7A3B;     // 热带雨林
    public static final int C_MOUNTAIN = 0xFFB9BCC4;   // 高山裸岩
    public static final int C_SHELF = 0xFF59A9D8;      // 浅海大陆架
    public static final int C_OCEAN = 0xFF2B6BB0;      // 大洋
    public static final int C_DEEP = 0xFF153E74;       // 深海

    /** 颜色图例文字（供 UI 绘制色卡） */
    public static final String[][] LEGEND = {
        {"冰原", hex(C_ICE)},
        {"针叶林", hex(C_TAIGA)},
        {"森林", hex(C_FOREST)},
        {"草原", hex(C_PLAINS)},
        {"荒漠", hex(C_DESERT)},
        {"雨林", hex(C_JUNGLE)},
        {"海洋", hex(C_OCEAN)}
    };

    private static String hex(int argb) {
        return String.format("0x%08X", argb);
    }

    /** 计算第 row 行对应的真实纬度（严格上北下南线性映射） */
    public static double rowLatitude(int row) {
        double frac = (row + 0.5) / H; // 0 在顶部 → +85°；1 在底部 → -60°
        return MAX_NORTH_LAT - frac * (MAX_NORTH_LAT - MIN_SOUTH_LAT);
    }

    /**
     * 生成整张预览图 ARGB 颜色数组，并返回陆地格数占比（供测试校验）。
     * @param cycleL 纬度周期（映射 W 列经度跨度）
     * @param seed 世界种子（决定海陆分布）
     * @param landFraction 目标陆地比例
     * @param spawnLatDeg 出生点纬度（仅用于标记线位置，由调用方画）
     */
    public static int[] render(int[] outOrNull, double cycleL, long seed, double landFraction) {
        int[] out = outOrNull != null ? outOrNull : new int[W * H];
        // 确定海陆阈值：使采样网格的陆地比例精确逼近 landFraction
        double[] field = new double[W * H];
        for (int r = 0; r < H; r++) {
            for (int c = 0; c < W; c++) {
                // 经度跨度约等于 cycleL/3，横向尺度平滑
                double x = (c - W * 0.5) * (cycleL / W / 3.0) * 0.55;
                double z = (r - H * 0.5) * (cycleL / H / 1.6) * 0.55;
                // 大陆性场：低频主板块 + 中频海湾/半岛
                double cont = GeoHashes.fbm2(x / 9000.0, z / 9000.0, seed, 4) * 0.72
                            + GeoHashes.fbm2(x / 2800.0, z / 2800.0, seed + 31L, 3) * 0.28;
                field[r * W + c] = cont;
            }
        }
        double[] sorted = field.clone();
        java.util.Arrays.sort(sorted);
        int seaCount = (int) Math.round(H * W * Math.max(0.1, Math.min(0.9, 1.0 - landFraction)));
        double seaThreshold = sorted[Math.max(0, Math.min(sorted.length - 1, seaCount))];

        for (int r = 0; r < H; r++) {
            double lat = rowLatitude(r); // 纬度严格上北下南
            for (int c = 0; c < W; c++) {
                double cont = field[r * W + c];
                double depthBelow = seaThreshold - cont;
                double altAbove = cont - seaThreshold;
                int color;
                if (cont < seaThreshold) {
                    if (depthBelow < 0.035) color = C_SHELF;
                    else if (depthBelow < 0.12) color = C_OCEAN;
                    else color = C_DEEP;
                } else {
                    // 海拔因子：局部山地噪声决定高山裸岩斑（少量、随地形山系而非杂乱撒点）
                    double x = (c - W * 0.5) * (cycleL / W / 3.0) * 0.55;
                    double z = (r - H * 0.5) * (cycleL / H / 1.6) * 0.55;
                    double mtn = GeoHashes.fbm2(x / 2100.0, z / 2100.0, seed + 99L, 3);
                    double a = Math.abs(lat);
                    boolean highMtn = mtn > 0.36 && altAbove > 0.05;

                    // 副热带高压干旱带：约 23° 附近 ±6°，荒漠带横穿大陆内部，但西/东岸与信风迎风侧有绿洲森林
                    boolean subtropicalDry = Math.abs(a - 23.0) < 5.8 && Math.abs(a - 23.0) < relEquatorHalfWidth();

                    if (highMtn) {
                        color = (Math.abs(lat) > 45 || mtn > 0.48) ? C_ICE : C_MOUNTAIN;
                    } else if (a >= 64) {
                        color = C_ICE;                                  // 冰原带
                    } else if (a >= 56) {
                        color = (cont > seaThreshold + 0.08) ? C_TUNDRA : C_TAIGA; // 苔原与寒带针叶林过渡
                    } else if (a >= 42) {
                        // 温带：迎风/大陆内部湿度差异 → 针叶林/混交林/草原交错
                        double moist = GeoHashes.fbm2(x / 5500.0, z / 5500.0, seed + 7L, 2);
                        color = moist > 0.05 ? C_FOREST : (moist > -0.2 ? C_PLAINS : C_TAIGA);
                    } else if (subtropicalDry) {
                        // 副热带干旱带（北纬 20°~30°）：内陆荒漠，沿海湿润小岛/海岸有森林草原
                        double coastness = Math.min(1.0, altAbove / 0.12); // 靠海低处略湿润
                        double m = GeoHashes.fbm2(x / 3800.0, z / 3800.0, seed + 17L, 2) + coastness * 0.25;
                        color = m > 0.18 ? C_PLAINS : (m > -0.05 ? C_SAVANNA : C_DESERT);
                    } else if (a >= 13) {
                        // 热带草原/季风气候带：雨季旱季交替，稀树草原与季雨林交错
                        color = altAbove > 0.14 ? C_PLAINS : C_SAVANNA;
                        double m = GeoHashes.fbm2(x / 4200.0, z / 4200.0, seed + 21L, 2);
                        if (m > 0.2) color = C_FOREST;
                    } else {
                        // 赤道多雨带：热带雨林
                        color = C_JUNGLE;
                    }
                }
                out[r * W + c] = color;
            }
        }
        return out;
    }

    private static double relEquatorHalfWidth() { return 7.0; }

    /** 返回出生点纬度在预览图中的 y 行号（用于画出生纬度参考横线） */
    public static double latitudeToRow(double latDeg) {
        double frac = (MAX_NORTH_LAT - latDeg) / (MAX_NORTH_LAT - MIN_SOUTH_LAT);
        return Math.max(0, Math.min(H - 1, frac * H));
    }
}
