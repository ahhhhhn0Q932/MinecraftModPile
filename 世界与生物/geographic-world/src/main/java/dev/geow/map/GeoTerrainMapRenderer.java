package dev.geow.map;

import dev.geow.geo.LatitudeMath;
import dev.geow.worldgen.biome.GeoBiomeSource;
import dev.geow.worldgen.chunk.GeoHeightMath;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

/**
 * 解析地形预览图渲染器：不加载任何区块，直接用解析高度+群系分类算出「未生成区域」的地形地图。
 * 输出 PNG：群系色 + 高度山体阴影 + 纬度参考线（赤道/回归线/极圈）+ 最高峰标记 + 玩家位置十字。
 */
public final class GeoTerrainMapRenderer {
    private GeoTerrainMapRenderer() {}

    public static File render(File out, int cx, int cz, int half, int size, long seed,
                              double cycleL, double spawnLat) throws Exception {
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        double zOff = (cycleL / (2 * Math.PI)) * Math.asin(Math.max(-1, Math.min(1, spawnLat / 90)));
        double scale = (half * 2.0) / size;
        int bestX = cx, bestZ = cz; double bestH = -1e9;
        int[] heights = new int[size * size];
        String[] keys = new String[size * size];
        // 降采样：当像素间距 < 8 格时按 8 格粗网格计算，临近像素共享最近粗格高度与群系（大幅加速渲染）
        int coarse = Math.max(1, (int) Math.round(Math.max(scale, 8.0) / scale));
        int coarseN = (size + coarse - 1) / coarse;
        double[] coarseH = new double[coarseN * coarseN];
        String[] coarseK = new String[coarseN * coarseN];
        for (int cy = 0; cy < coarseN; cy++) {
            int wz = (int) Math.round(cz - half + Math.min(size - 1, cy * coarse) * scale);
            for (int cx2 = 0; cx2 < coarseN; cx2++) {
                int wx = (int) Math.round(cx - half + Math.min(size - 1, cx2 * coarse) * scale);
                double h = GeoHeightMath.surfaceHeight(wx, wz, seed, -58, 636, dev.geow.world.GeoWorldContext.params().landFraction, dev.geow.world.GeoWorldContext.params().plateStrength);
                coarseH[cy * coarseN + cx2] = h;
                if (h > bestH) { bestH = h; bestX = wx; bestZ = wz; }
                coarseK[cy * coarseN + cx2] = dev.geow.worldgen.biome.GeoBiomeSource.classifyKeyStatic(wx, wz, seed, cycleL, spawnLat);
            }
        }
        for (int py = 0; py < size; py++) {
            for (int px = 0; px < size; px++) {
                int ci = (py / coarse) * coarseN + (px / coarse);
                int h = (int) coarseH[ci];
                heights[py * size + px] = h;
                keys[py * size + px] = coarseK[ci];
            }
        }
        if (false) for (int py = 0; py < size; py++) {
            int wz = (int) Math.round(cz - half + py * scale);
            for (int px = 0; px < size; px++) {
                int wx = (int) Math.round(cx - half + px * scale);
                double h = GeoHeightMath.surfaceHeight(wx, wz, seed, -64, 636, 0.45);
                heights[py * size + px] = (int) h;
                if (h > bestH) { bestH = h; bestX = wx; bestZ = wz; }
                keys[py * size + px] = GeoBiomeSource.classifyKeyStatic(wx, wz, seed, cycleL, spawnLat);
            }
        }
        for (int py = 0; py < size; py++) {
            for (int px = 0; px < size; px++) {
                int i = py * size + px;
                int h = heights[i];
                int[] rgb = biomeColor(keys[i], h);
                int hl = px > 0 ? heights[i - 1] : h;
                int hu = py > 0 ? heights[i - size] : h;
                double shade = 1.0 + Math.max(-0.35, Math.min(0.35, ((h - hl) + (h - hu)) * 0.012));
                int r = clamp((int) (rgb[0] * shade)), g = clamp((int) (rgb[1] * shade)), b = clamp((int) (rgb[2] * shade));
                img.setRGB(px, py, (r << 16) | (g << 8) | b);
            }
        }
        java.awt.Graphics2D g2 = img.createGraphics();
        g2.setColor(new java.awt.Color(255, 255, 255, 160));
        double[] lats = {0, 23.5, -23.5, 66.56, -66.56};
        for (double lat : lats) {
            double z = LatitudeMath.zOfLatitude(lat, 1, cycleL, zOff);
            int py = (int) Math.round((z - (cz - half)) / scale);
            if (py >= 0 && py < size) {
                g2.drawLine(0, py, size, py);
                g2.drawString(String.format("%.1f°", lat), 4, Math.max(10, py - 2));
            }
        }
        int mx = (int) Math.round((bestX - (cx - half)) / scale), my = (int) Math.round((bestZ - (cz - half)) / scale);
        g2.setColor(java.awt.Color.RED);
        g2.fillPolygon(new int[]{mx, mx - 6, mx + 6}, new int[]{my - 8, my + 4, my + 4}, 3);
        g2.drawString(String.format("峰 Y=%d", (int) bestH), Math.min(size - 70, mx + 8), my);
        int px0 = size / 2, py0 = size / 2;
        g2.setColor(java.awt.Color.WHITE);
        g2.drawLine(px0 - 6, py0, px0 + 6, py0); g2.drawLine(px0, py0 - 6, px0, py0 + 6);
        g2.drawString(String.format("范围 ±%d 格  种子 %d", half, seed), 4, size - 6);
        g2.dispose();
        ImageIO.write(img, "png", out);
        return out;
    }

    private static int clamp(int v) { return Math.max(0, Math.min(255, v)); }

    private static int[] biomeColor(String k, int h) {
        if (k.endsWith("_ocean")) {
            if (k.contains("frozen")) return new int[]{150, 195, 225};
            if (k.contains("cold")) return new int[]{35, 82, 135};
            if (k.contains("warm")) return new int[]{38, 138, 178};
            if (k.contains("lukewarm")) return new int[]{32, 120, 168};
            return k.startsWith("deep") ? new int[]{21, 62, 116} : new int[]{43, 107, 176};
        }
        if (h < 62) return new int[]{21, 62, 116};
        if (h < 64) return new int[]{43, 107, 176};
        switch (k) {
            case "beach": case "snowy_beach": return new int[]{224, 205, 140};
            case "desert": return new int[]{224, 190, 114};
            case "badlands": case "eroded_badlands": case "wooded_badlands": return new int[]{176, 96, 60};
            case "jungle": case "bamboo_jungle": return new int[]{31, 122, 59};
            case "sparse_jungle": return new int[]{64, 140, 70};
            case "savanna": case "savanna_plateau": case "windswept_savanna": return new int[]{196, 180, 88};
            case "taiga": case "snowy_taiga": case "old_growth_pine_taiga": case "old_growth_spruce_taiga": return new int[]{47, 97, 72};
            case "snowy_plains": case "ice_spikes": return new int[]{237, 244, 250};
            case "grove": case "snowy_slopes": return new int[]{157, 176, 160};
            case "meadow": case "cherry_grove": return new int[]{140, 190, 120};
            case "dark_forest": return new int[]{42, 74, 40};
            case "forest": case "flower_forest": case "birch_forest": case "old_growth_birch_forest": return new int[]{77, 139, 76};
            case "stony_peaks": case "jagged_peaks": case "frozen_peaks": case "stony_shore": return new int[]{150, 152, 158};
            case "swamp": case "mangrove_swamp": return new int[]{88, 112, 70};
            case "mushroom_fields": return new int[]{150, 110, 150};
            default:
                if (h > 240) return new int[]{235, 240, 246};
                if (h > 170) return new int[]{150, 152, 158};
                return new int[]{165, 185, 98};
        }
    }
}
