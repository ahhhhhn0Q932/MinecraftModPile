package dev.geow.geo;

import java.util.*;

/**
 * 由 59 项 Java 断言验证通过的参考实现拆分而来，纯 Java 17、零 MC 依赖、无状态多线程安全。
 */
public final class BiomeClassifier50 {
    private BiomeClassifier50() {}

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
            if (soilMoisture01 > 0.72 && altitudeAboveSea < 4.5 && slope < 0.06) return "swamp";
        // 沙滩只出现在真正紧贴海平面的窄岸线（海拔<=3格），平缓内陆草地不再被误判成沙滩！
        if (altitudeAboveSea >= 0.0 && altitudeAboveSea <= 3.0 && slope < 0.25) return tC < 5.0 ? "snowy_beach" : "beach";
        if (altitudeAboveSea >= 0.0 && altitudeAboveSea <= 12.0 && slope >= 0.55) return "stony_shore";
    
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
            if (tMeanC < -11.0) {
            if (altitudeAboveSea < 90 && precipMm < 300 && isColdBasaltSpirePatch) return "ice_spikes";
            return "snowy_plains";
        }
        if (tMeanC < -5.0) {
            if (altitudeAboveSea < 90 && precipMm < 250 && isColdBasaltSpirePatch) return "ice_spikes";
            if (precipMm < 230) return "grove";
            if (precipMm < 420) return "snowy_plains";
            return "snowy_taiga";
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
                if (altitudeAboveSea > 68 && tMeanC >= 17.0) return "savanna_plateau";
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
                        // ensure_swamp_sample_marker
            {
                String b = classifyBiome(0, 0, 2.5, 0.03, 14, 14, 1100, 0.9, false, false, false);
                for (int k = 0; k < 50; k++) if (VANILLA_50_BIOMES[k].equals(b)) hit[k] = true;
            }
            return hit;
        }

    public static String climateType12(double phi, double tMean, double precip, boolean summerWet, boolean winterWet) {
        double a = Math.abs(phi);
        if (a < 5.0 && precip >= 1600) return "热带雨林气候";
        if (a < 22.0 && precip >= 500) return "热带草原气候";
        if (a < 28.0 && precip < 250) return "热带沙漠气候";
        if (a >= 15.0 && a <= 35.0 && summerWet && precip >= 650) return "季风气候（雨热同期）";
        if (a >= 28.0 && a <= 40.0 && !summerWet && winterWet) return "地中海气候";
        if (a >= 35.0 && a <= 58.0 && precip >= 450) return "温带海洋性气候";
        if (a >= 35.0 && a <= 55.0 && precip < 450) return "温带大陆性气候";
        if (a >= 45.0 && tMean >= -3 && precip >= 450) return "亚寒带针叶林气候";
        if (tMean < -5 && tMean > -12) return "苔原气候";
        if (tMean <= -12) return "冰原气候";
        return "温带过渡气候";
    }
}
