package dev.geow;

import dev.geow.geo.GeoWeatherMath;
import dev.geow.geo.LatitudeMath;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GeoWeatherMathTest {
    private double rateAt(double targetLat, double doyDays) {
        double L = 240000, sp = 40;
        double zOff = (L / (2 * Math.PI)) * Math.asin(sp / 90);
        double z = LatitudeMath.zOfLatitude(targetLat, 1, L, zOff);
        long tod = (long) (doyDays * 24000);
        int hits = 0, n = 0;
        for (long w = 0; w < 40; w++) {
            var s = GeoWeatherMath.evaluate(tod + w * 6000L, 0, (int) z, 12345L, L, sp, 96, 23.44, true, false);
            if (s.raining()) hits++;
            n++;
        }
        return hits / (double) n;
    }

    @Test
    void equatorWetterThanSubtropicalHighAndPolarSnow() {
        double eq = rateAt(2.0, 18);      // 春分附近赤道
        double sub = rateAt(25.0, 18);    // 副高干旱带
        assertTrue(eq > sub * 3.0, "赤道降水频率应显著高于副高干旱带: eq=" + eq + " sub=" + sub);
        var polar = GeoWeatherMath.evaluate(18 * 24000L, 0, (int) LatitudeMath.zOfLatitude(78, 1, 240000, (240000 / (2 * Math.PI)) * Math.asin(40.0 / 90)), 12345L, 240000, 40, 96, 23.44, true, false);
        assertTrue(polar.snow(), "极地 78° 降水应为雪");
    }

    @Test
    void mediterraneanDrySummerWetWinter() {
        double summer = rateAt(30.0, 30.0);  // 北半球夏初（副高北移控制地中海）
        double winter = rateAt(30.0, 78.0);  // 北半球冬至（西风带南移）
        assertTrue(winter > summer * 1.8, "副高沿岸冬季应比夏季湿得多: winter=" + winter + " summer=" + summer);
    }
}
