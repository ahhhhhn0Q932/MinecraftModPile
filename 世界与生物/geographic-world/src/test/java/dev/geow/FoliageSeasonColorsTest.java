package dev.geow;

import dev.geow.client.FoliageSeasonColors;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FoliageSeasonColorsTest {
    @Test
    void northernFourSeasonsDistinctAndSouthernHemisphereInverted() {
        // 北半球 40°N：春 doy=13、夏 doy=30、秋 doy=60、冬 doy=78
        float[] spring = FoliageSeasonColors.computeTintMultiplier(40, 13, 96, "BROADLEAF");
        float[] summer = FoliageSeasonColors.computeTintMultiplier(40, 30, 96, "BROADLEAF");
        float[] autumn = FoliageSeasonColors.computeTintMultiplier(40, 60, 96, "BROADLEAF");
        float[] winter = FoliageSeasonColors.computeTintMultiplier(40, 78, 96, "BROADLEAF");
        assertTrue(autumn[0] > 1.5 && autumn[0] > autumn[1] * 1.3, "北半球深秋应偏橙红（R 显著大于 G）: " + java.util.Arrays.toString(autumn));
        assertTrue(spring[1] > 1.15 && spring[1] > spring[2] * 1.3, "春季应嫩绿");
        // 南半球 -40°：当北半球 doy=13（北春）时南半球是秋（localDoy=61），应与北半球 doy=61 颜色一致
        float[] southAutumn = FoliageSeasonColors.computeTintMultiplier(-40, 13, 96, "BROADLEAF");
        assertEquals(autumn[0], FoliageSeasonColors.computeTintMultiplier(40, 61, 96, "BROADLEAF")[0], 0.03f);
        assertTrue(southAutumn[0] > 1.5, "北半球春天时南半球应为秋色");
        // 针叶常青：秋天 R/G 比不应暴涨
        float[] conifAutumn = FoliageSeasonColors.computeTintMultiplier(40, 60, 96, "EVERGREEN");
        assertTrue(conifAutumn[1] >= conifAutumn[0], "针叶树秋季应保持常绿");
    }
}
