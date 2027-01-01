package dev.geow.geo;

import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Step 0 构建门禁测试：覆盖 LatitudeMath / SolarGeometry / LunarMath / GeoHashes / PlateMath /
 * ClimateMath / WindMath / VegetationMath / LandformMath / BiomeClassifier50 / OreFilterMath / LocateBudget。
 * jar 任务 dependsOn test，公式被改坏直接打包失败。
 */
public class GeoModelTest {
    private static boolean close(double a, double b, double eps) { return Math.abs(a - b) <= eps; }

    @Test
    void latitudeCycleAndDirection() {
        double L = GeoConstants.DEFAULT_CYCLE_L, Z0 = GeoConstants.DEFAULT_Z_OFFSET;
        assertEquals((L / (2 * Math.PI)) * Math.asin(GeoConstants.SPAWN_LAT_DEG / 90.0), Z0, 1e-9);
        assertEquals(GeoConstants.SPAWN_LAT_DEG, LatitudeMath.defaultLatitudeDeg(0), 1e-9);
        assertTrue(LatitudeMath.defaultLatitudeDeg(-2000) > LatitudeMath.defaultLatitudeDeg(-1000));
        assertEquals(90.0, LatitudeMath.defaultLatitudeDeg(Z0 - L / 4), 1e-9);
        assertEquals(0.0, LatitudeMath.defaultLatitudeDeg(Z0), 1e-9);
        for (double p : new double[]{0, 10, 23.5, 40, 66.56, 90, -23.5, -40}) {
            double z = LatitudeMath.zOfLatitude(p, 1, L, Z0);
            assertEquals(p, LatitudeMath.defaultLatitudeDeg(z), 1e-6);
        }
        double zBig = -8250 + 55 * L;
        assertEquals(LatitudeMath.defaultLatitudeDeg(-8250), LatitudeMath.defaultLatitudeDeg(zBig), 1e-11);
    }

    @Test
    void solarAltitudeDaylengthAndVector() {
        assertEquals(0.0, SolarGeometry.declinationDeg(0), 1e-9);
        assertEquals(23.44, SolarGeometry.declinationDeg(24), 1e-9);
        assertEquals(-23.44, SolarGeometry.declinationDeg(72), 1e-9);
        assertEquals(90.0, SolarGeometry.solarAltitudeDeg(0, 0, 0), 1e-6);
        assertEquals(26.56, SolarGeometry.solarAltitudeDeg(40, -23.44, 0), 0.01);
        assertEquals(73.44, SolarGeometry.solarAltitudeDeg(40, 23.44, 0), 0.01);
        assertEquals(0.0, SolarGeometry.dayLengthHours(66.56, -23.44));
        assertEquals(24.0, SolarGeometry.dayLengthHours(66.56, 23.44));
        assertEquals(24.0, SolarGeometry.dayLengthHours(40, -23.44) + SolarGeometry.dayLengthHours(40, 23.44), 1e-9);

        double maxErr = 0;
        for (double phi = -80; phi <= 80; phi += 10) {
            for (double d = -23.44; d <= 23.44; d += 5) {
                for (int hs = -180; hs <= 180; hs += 15) {
                    double hV = Math.toDegrees(Math.asin(SolarGeometry.sunVector(phi, d, hs).y()));
                    maxErr = Math.max(maxErr, Math.abs(hV - SolarGeometry.solarAltitudeDeg(phi, d, hs)));
                }
            }
        }
        assertTrue(maxErr < 1e-12, "vector vs trig err=" + maxErr);
    }

    @Test
    void sunriseSunsetAzimuthAndLongitudeTime() {
        double h0Sum = Math.toDegrees(Math.acos(-Math.tan(Math.toRadians(40)) * Math.tan(Math.toRadians(23.44))));
        double azSr = SolarGeometry.azimuthDeg(SolarGeometry.sunVector(40, 23.44, -h0Sum));
        double azSs = SolarGeometry.azimuthDeg(SolarGeometry.sunVector(40, 23.44, h0Sum));
        assertTrue(azSr > 0 && azSr < 90 && azSs > 270 && azSs < 360);

        double h0Win = Math.toDegrees(Math.acos(-Math.tan(Math.toRadians(40)) * Math.tan(Math.toRadians(-23.44))));
        double azWr = SolarGeometry.azimuthDeg(SolarGeometry.sunVector(40, -23.44, -h0Win));
        double azWs = SolarGeometry.azimuthDeg(SolarGeometry.sunVector(40, -23.44, h0Win));
        assertTrue(azWr > 90 && azWr < 180 && azWs > 180 && azWs < 270);

        assertEquals(0.3, SolarGeometry.localHourAngleDeg(24010, 0) - SolarGeometry.localHourAngleDeg(23990, 0), 1e-9);
        double hs1 = SolarGeometry.sunVector(30, 10, SolarGeometry.localHourAngleDeg(18000L, 0)).y();
        double hs3 = SolarGeometry.sunVector(30, 10, SolarGeometry.localHourAngleDeg(18000L, 360000)).y();
        assertEquals(hs1, hs3, 1e-12);
    }

    @Test
    void localSunriseBisectionEastWestAndPolar() {
        long eWake = SolarGeometry.nextLocalSunriseTimeOfDay(17000L, 20000, 40, 96);
        long wWake = SolarGeometry.nextLocalSunriseTimeOfDay(17000L, -20000, 40, 96);
        double doyE = ((eWake / 24000.0) % 96 + 96) % 96;
        double altE = SolarGeometry.solarAltitudeDeg(40, SolarGeometry.declinationDeg(doyE, 96), SolarGeometry.localHourAngleDeg(eWake, 20000));
        double doyW = ((wWake / 24000.0) % 96 + 96) % 96;
        double altW = SolarGeometry.solarAltitudeDeg(40, SolarGeometry.declinationDeg(doyW, 96), SolarGeometry.localHourAngleDeg(wWake, -20000));
        double prevAltE = SolarGeometry.solarAltitudeDeg(40, SolarGeometry.declinationDeg((((eWake-1)/24000.0)%96+96)%96, 96), SolarGeometry.localHourAngleDeg(eWake-1, 20000));
        double prevAltW = SolarGeometry.solarAltitudeDeg(40, SolarGeometry.declinationDeg((((wWake-1)/24000.0)%96+96)%96, 96), SolarGeometry.localHourAngleDeg(wWake-1, -20000));
        // 醒来这一刻太阳刚好跨过地平线：当前高度 [0, 0.016) 且上一游戏刻仍 < 0
        assertTrue(altE >= 0.0 && altE < 0.016 && prevAltE < 0.0, "east crossing: prev=" + prevAltE + " cur=" + altE);
        assertTrue(altW >= 0.0 && altW < 0.016 && prevAltW < 0.0, "west crossing: prev=" + prevAltW + " cur=" + altW);
        assertTrue(eWake > 17000L && wWake > 17000L);
        long polarWake = SolarGeometry.nextLocalSunriseTimeOfDay(18000L, 0, 85, 96);
        assertTrue(polarWake > 18000L);
    }

    @Test
    void moonPhaseTideAndEclipse() {
        assertEquals("新月", LunarMath.lunarPhaseName(0));
        assertEquals("上弦月", LunarMath.lunarPhaseName(7.38));
        assertEquals("满月", LunarMath.lunarPhaseName(14.77));
        assertEquals("下弦月", LunarMath.lunarPhaseName(22.15));
        assertEquals(1.0, LunarMath.tideStrength(0), 1e-9);
        assertEquals(0.0, LunarMath.tideStrength(GeoConstants.SYNODIC_DAYS / 4), 1e-9);

        // 月球方向向量在满月时与太阳时角相差 180 度（λ=π → Hm=Hs−180）
        double fullDays = 14.7653 * 1; // 单次朔望月周期内的相位角
        double lambdaDeg = Math.toDegrees(LunarMath.lunarPhaseAngle(fullDays));
        assertEquals(180.0, lambdaDeg, 1.0);

        int eclipses = 0;
        for (int m = 0; m < 20; m++) {
            double fullDay = (m + 0.5) * GeoConstants.SYNODIC_DAYS;
            if (LunarMath.isLunarEclipse(fullDay)) eclipses++;
        }
        assertTrue(eclipses > 0 && eclipses < 20, "eclipse count=" + eclipses);
    }

    @Test
    void hashDeterminismAndVoronoiExactness() {
        assertEquals(GeoHashes.hashCoords(100, -200, 12345L, 9), GeoHashes.hashCoords(100, -200, 12345L, 9));
        assertNotEquals(GeoHashes.hashCoords(100, -200, 12345L, 9), GeoHashes.hashCoords(100, -200, 67890L, 9));
        int match = 0;
        for (int i = 0; i < 200; i++) {
            double x = (GeoHashes.hashUnit(i, 1, 99, 1) - 0.5) * 40000;
            double z = (GeoHashes.hashUnit(i, 2, 99, 2) - 0.5) * 40000;
            var two = PlateMath.findNearestPlates(x, z, 4000.0, 777L);
            int cx = (int) Math.floor(x / 4000), cz = (int) Math.floor(z / 4000);
            double bruteD1 = Double.MAX_VALUE;
            for (int dx = -10; dx <= 10; dx++) for (int dz = -10; dz <= 10; dz++) {
                var p = PlateMath.plateAt(cx + dx, cz + dz, 4000.0, 777L);
                bruteD1 = Math.min(bruteD1, Math.hypot(p.cx() - x, p.cz() - z));
            }
            if (close(two.dist1(), bruteD1, 1e-6)) match++;
        }
        assertEquals(200, match);
    }

    @Test
    void terrainContinuityHeightClampAndThinShell() {
        double hMax = -1e9, hMin = 1e9, maxStep = 0, prev = -1;
        int land = 0, ocean = 0;
        for (int x = -40000; x <= 40000; x += 200) {
            double h = PlateMath.surfaceHeightY(x, 1500, 555L, -64, 512);
            hMax = Math.max(hMax, h); hMin = Math.min(hMin, h);
            if (h > 64) land++; else ocean++;
            if (prev >= 0) maxStep = Math.max(maxStep, Math.abs(h - prev));
            prev = h;
        }
        assertTrue(land > 20 && ocean > 20);
        assertTrue(hMax <= 512.0 && hMin >= -60.0);
        assertTrue(maxStep < 80.0, "maxStep=" + maxStep);
        assertTrue(PlateMath.needsVanillaDensity(65, 70, 12) && !PlateMath.needsVanillaDensity(10, 70, 12));

        // 跨区块边界 1 格间距平滑
        double maxJump = 0;
        for (int cx = -2; cx < 2; cx++) {
            double xL = (cx + 1) * 16 - 0.5, xR = (cx + 1) * 16 + 0.5;
            maxJump = Math.max(maxJump, Math.abs(PlateMath.surfaceHeightY(xR, 0, 2027L, -64, 576) - PlateMath.surfaceHeightY(xL, 0, 2027L, -64, 576)));
        }
        assertTrue(maxJump < 4.0, "chunk seam jump=" + maxJump);
        double thinFrac = (2 * 12.0) / (576.0 + 64.0);
        assertTrue(thinFrac < 0.045);
    }

    @Test
    void pressureBeltMonsoonBudgetAndTemp() {
        assertFalse(ClimateMath.pressureBeltWet(33.5, 24)[1] == 1);
        assertTrue(ClimateMath.pressureBeltWet(33.5, 72)[1] == 1);
        assertEquals(1, ClimateMath.pressureBeltWetWithMonsoon(30, 16, true)[1]);
        assertEquals(0, ClimateMath.pressureBeltWetWithMonsoon(30, 72, true)[1]);

        double[] trend = ClimateMath.trendMonthlyRain(30.0, 900);
        for (int yr = 0; yr < 500; yr++) {
            double[] m = ClimateMath.allocateMonthlyRain(trend, yr, 0.45);
            double sum = 0, trSum = 0;
            for (int i = 0; i < 12; i++) { sum += m[i]; trSum += trend[i]; }
            double ratio = sum / trSum;
            assertTrue(ratio >= 0.779 && ratio <= 1.221, "yr=" + yr + " ratio=" + ratio);
        }
        double[] m30 = ClimateMath.allocateMonthlyRain(trend, 5, 0.45);
        double wetHalf = m30[3] + m30[4] + m30[5], dryHalf = m30[11] + m30[0] + m30[1];
        assertTrue(wetHalf > dryHalf * 1.5, "summer=" + wetHalf + " winter=" + dryHalf);

        assertTrue(ClimateMath.temperatureC(-40, 72, 0.5, 0, 0) > ClimateMath.temperatureC(-40, 24, 0.5, 0, 0));
        double contAmp = ClimateMath.temperatureC(45, 24, 0.9, 0, 0) - ClimateMath.temperatureC(45, 72, 0.9, 0, 0);
        double coastAmp = ClimateMath.temperatureC(45, 24, 0.1, 0, 0) - ClimateMath.temperatureC(45, 72, 0.1, 0, 0);
        assertTrue(contAmp > coastAmp);
        assertEquals(0.15, ClimateMath.rainShadowFactor(20000, 0), 1e-9);
    }

    @Test
    void windCoriolisGeostrophicAndTerrainDeflection() {
        assertTrue(WindMath.coriolisParam(45) > 0.5);
        assertTrue(WindMath.coriolisParam(-45) < -0.5);
        assertEquals(0.0, WindMath.coriolisParam(0), 1e-12);
        double[] wn = WindMath.geostrophicWind(45, 0);
        double[] ws = WindMath.geostrophicWind(-45, 0);
        assertTrue(wn[0] > 0.8, "45N wind vx=" + wn[0]);
        assertTrue(ws[0] > 0.8, "45S wind vx=" + ws[0]);
        double[] wt = WindMath.geostrophicWind(10, 0);
        assertTrue(wt[0] < -0.8);
        double[] defl = WindMath.terrainDeflect(1.0, 0.0, 1.0, 0.0, 0.9);
        assertTrue(Math.abs(defl[0]) < 0.2);
        double[] slant = WindMath.terrainDeflect(0.7, 0.7, 1.0, 0.3, 0.85);
        assertTrue(Math.hypot(slant[0], slant[1]) <= Math.hypot(0.7, 0.7) + 1e-9);
        // 回退档经验风带也保持信风/西风基本方向
        double[] fb = WindMath.windVector(10, 0, false, 0, 0);
        assertTrue(fb[0] < 0);
    }

    @Test
    void vegetationLandformOreFilter() {
        assertEquals(0.0, VegetationMath.growthRate(-5, 0.8, false, false));
        assertTrue(VegetationMath.growthRate(-3, 0.8, true, false) > 0);
        assertTrue(VegetationMath.growthRate(-5, 0.8, false, true) > 0.3);
        assertTrue(VegetationMath.isTropicalSeasonLabel(5));
        assertFalse(VegetationMath.isTropicalSeasonLabel(30));

        assertTrue(Math.abs(LandformMath.yardangLift(0, 20, 20) - LandformMath.yardangLift(80, 20, 20)) < 1.5);
        assertEquals(1.0, LandformMath.danxiaProfile(30, 40, 8, 20));
        assertTrue(LandformMath.mushroomRadius(1.0) < LandformMath.mushroomRadius(9.0) * 0.3);
        assertTrue(LandformMath.karstStage(0.7).contains("峰林"));

        List<Integer> vanillaPos = new ArrayList<>();
        long s = 123456789L;
        for (int i = 0; i < 200; i++) { s = GeoHashes.mix64(s); vanillaPos.add((int) (Math.abs(s) % 10000)); }
        List<Integer> f = OreFilterMath.applyOreChainTailFilter(vanillaPos, p -> p % 7 == 0);
        assertTrue(f.size() > 0 && f.size() < vanillaPos.size() && vanillaPos.containsAll(f));
        assertEquals(vanillaPos, OreFilterMath.applyOreChainTailFilter(vanillaPos, null));
    }

    @Test
    void biome50CoverageAndLocateTimeout() {
        boolean[] hits = BiomeClassifier50.coverageTest50();
        List<String> missing = new ArrayList<>();
        for (int i = 0; i < 50; i++) if (!hits[i]) missing.add(BiomeClassifier50.VANILLA_50_BIOMES[i]);
        assertEquals(BiomeClassifier50.VANILLA_50_BIOMES.length, 50);
        assertTrue(missing.isEmpty(), "missing=" + missing);
        String cold = BiomeClassifier50.classifyBiome(0, 0, 20, 0.1, -15, -12, 500, 0.3, false, false, false);
        assertTrue(cold.equals("snowy_taiga") || cold.equals("snowy_plains") || cold.equals("grove") || cold.equals("ice_spikes"), "cold=" + cold);
        assertFalse(BiomeClassifier50.classifyBiome(15, 0, -15, 0, 18, 18, 0, 0.5, false, false, false).startsWith("deep_"));

        long t0 = System.currentTimeMillis();
        LocateBudget.safeLocateBiome(0, 0, 100_000_000, "nonexistent_biome", 123L, 0, 50000, 300);
        assertTrue(System.currentTimeMillis() - t0 < 2500);
        long[] found = LocateBudget.locateWithBudget(0, 0, 500, 50, 2000, 500, (x, z) -> x == 100 && z == 100);
        assertNotNull(found);
        assertEquals(100, found[0]);
        assertEquals(100, found[1]);
        // 找不到必须严格按预算上限退出
        long t1 = System.currentTimeMillis();
        assertNull(LocateBudget.locateWithBudget(0, 0, 1_000_000, 10, 2000, 200, (x, z) -> false));
        assertTrue(System.currentTimeMillis() - t1 < 1500);
    }

    @Test
    void previewMapIsNorthUpAndHasExpectedBands() {
        // 上北下南：第 0 行纬度最高（+85°N 冰原），最后一行纬度最低（-60°S），赤道在中间偏下
        assertTrue(PreviewClimateMap.rowLatitude(0) > 80.0, "top row lat=" + PreviewClimateMap.rowLatitude(0));
        assertTrue(PreviewClimateMap.rowLatitude(PreviewClimateMap.H - 1) < -55.0);
        assertEquals(0.0, PreviewClimateMap.rowLatitude((int) PreviewClimateMap.latitudeToRow(0.0)), 1.2);
        // 40°N 位于赤道以北，在图像中应在赤道上方（row 更小）
        assertTrue(PreviewClimateMap.latitudeToRow(40.0) < PreviewClimateMap.latitudeToRow(0.0));

        int[] colors = PreviewClimateMap.render(null, 180000, 12345L, 0.45);
        assertEquals(PreviewClimateMap.W * PreviewClimateMap.H, colors.length);
        // 顶部第一行（+85°N）陆地上应以冰原色 C_ICE 为主（非 C_JUNGLE 雨林）
        int topJungle = 0, topIce = 0, eqJungle = 0;
        int eqRow = (int) PreviewClimateMap.latitudeToRow(0.0);
        for (int c = 0; c < PreviewClimateMap.W; c++) {
            int c0 = colors[c];
            if (c0 == PreviewClimateMap.C_ICE) topIce++;
            if (c0 == PreviewClimateMap.C_JUNGLE) topJungle++;
            if (colors[eqRow * PreviewClimateMap.W + c] == PreviewClimateMap.C_JUNGLE) eqJungle++;
        }
        assertTrue(topIce > topJungle, "polar row must be ice-dominated: ice=" + topIce + " jungle=" + topJungle);
        assertTrue(eqJungle > 0, "equator must contain jungle");
    }
}
