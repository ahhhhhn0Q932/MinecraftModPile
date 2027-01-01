package dev.geow;

import dev.geow.geo.BiomeClassifier50;
import dev.geow.geo.LatitudeMath;
import dev.geow.worldgen.climate.GeographyField;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class Step4GeographyFieldTest {

    @Test
    void fiftyBiomesReachableInClassifierSpace() {
        boolean[] hit = BiomeClassifier50.coverageTest50();
        int count = 0; List<String> missing = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            if (hit[i]) count++;
            else missing.add(BiomeClassifier50.VANILLA_50_BIOMES[i]);
        }
        assertEquals(50, count, "分类器必须 50 群系全部可达，缺失: " + missing);
    }

    @Test
    void equatorAndPolarBiomesCorrectAlongMeridian() {
        long seed = 20270101L;
        // 沿多条经线（避开海洋）采样，确认赤道产热带群系、极地产冰原/苔原
        boolean equatorTropicalFound = false, polarColdFound = false, desertBandFound = false, taigaFound = false;
        for (int x = -15000; x <= 15000; x += 500) {
            for (double targetLat : new double[]{0, 4, 15, 25, 35, 40, 52, 62, 70, 78}) {
                double L = 240000.0, sp = 40.0;
                double zOff = (L / (2 * Math.PI)) * Math.asin(sp / 90.0);
                double z = LatitudeMath.zOfLatitude(targetLat, 1, L, zOff);
                var s = GeographyField.sample(x, z, seed, L, sp, 96, 23.44, 18);
                if (s.waterDepth() > 0) continue;
                String k = s.biomeKey();
                if (Math.abs(targetLat) < 6 && (k.equals("jungle") || k.equals("sparse_jungle") || k.equals("bamboo_jungle"))) equatorTropicalFound = true;
                if (targetLat > 70 && (k.equals("snowy_plains") || k.equals("ice_spikes") || k.equals("grove"))) polarColdFound = true;
                if (targetLat > 20 && targetLat < 30 && k.equals("desert")) desertBandFound = true;
                if (targetLat >= 48 && targetLat <= 64 && (k.contains("taiga") || k.equals("grove"))) taigaFound = true;
            }
        }
        assertTrue(equatorTropicalFound, "赤道带必须产出热带雨林/季雨林");
        assertTrue(polarColdFound, "极地纬度必须产出冰原/苔原");
        assertTrue(desertBandFound, "副高带必须能产出荒漠");
        assertTrue(taigaFound, "寒温带纬度必须能产出泰加林");
    }

    @Test
    void latitudeMonotonicNearSpawnAndFourFoldScaleGuard() {
        // 验证 z 越小纬度越高（防 quart 坐标误把 z/4 当成纬度输入导致方向/纬度全乱）
        double L = 240000, zOff = (L / (2 * Math.PI)) * Math.asin(40.0 / 90.0);
        double phiAt606 = LatitudeMath.latitudeDeg(606, L, zOff);
        double phiAt151 = LatitudeMath.latitudeDeg(151, L, zOff);
        assertTrue(Math.abs(phiAt606 - phiAt151) > 0.5, "quart 尺度修复后 606 与 151 纬度必须不同");
        assertTrue(phiAt606 > 36.0 && phiAt606 < 40.0, "z=606 在 L=240000, spawn=40N 下应约为 38.8°N（若坐标被错除4则算到42°N）");
    }

    @Test
    void climateSeasonalityMediterraneanAndMonsoonExist() {
        long seed = 777L;
        double L = 240000, sp = 40.0;
        boolean med = false, mons = false;
        for (int x = -30000; x <= 30000; x += 400) {
            for (double lat : new double[]{28, 32, 35}) {
                double zOff = (L / (2 * Math.PI)) * Math.asin(sp / 90.0);
                double z = LatitudeMath.zOfLatitude(lat, 1, L, zOff);
                var s = GeographyField.sample(x, z, seed, L, sp, 96, 23.44, 18);
                if (s.waterDepth() > 0) continue;
                if (s.winterWet() && !s.summerWet()) med = true;
                if (s.summerWet() && !s.winterWet()) mons = true;
            }
        }
        final boolean fmed = med, fmons = mons;
        final double fL = L, fsp = sp;
        assertTrue(med && mons, () -> {
            StringBuilder diag = new StringBuilder("med=" + fmed + " mons=" + fmons + " samples:");
            int n = 0;
            for (int x = -30000; x <= 30000 && n < 8; x += 400) {
                double z = LatitudeMath.zOfLatitude(32, 1, fL, (fL / (2 * Math.PI)) * Math.asin(fsp / 90));
                var s = GeographyField.sample(x, z, seed, fL, fsp, 96, 23.44, 18);
                if (s.waterDepth() > 0) continue;
                diag.append(String.format(" [x=%d P_s=%.0f P_w=%.0f wet=%s/%s]", x, s.summerPrecipMm(), s.winterPrecipMm(), s.summerWet(), s.winterWet()));
                n++;
            }
            return diag.toString();
        });
    }
}
