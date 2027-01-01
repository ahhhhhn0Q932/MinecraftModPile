package dev.geow.client;

import dev.geow.GeoConfig;
import dev.geow.geo.LatitudeMath;
import dev.geow.world.GeoWorldParams;
import net.fabricmc.fabric.api.client.render.ColorProviderRegistry;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.color.block.BlockColorProvider;
import net.minecraft.world.biome.Biome;
import net.minecraft.registry.entry.RegistryEntry;

/**
 * 树叶季节染色（0.4.2，Step 4 阶段视觉季相）：
 * - 包装原版群系叶色 provider 取得当地群系基础色，再按「南/北半球当地年内日 doy」叠加季节色板；
 * - 落叶阔叶（橡木/桦木/丛林/深色橡木/樱花树叶）有春嫩绿→夏浓绿→秋金黄橙红→冬灰褐的季相；
 * - 云杉/针叶保持常青（冬季仅略微加深，不变黄脱落）；
 * - 南北半球反相：南半球 localDoy = doy + yearDays/2；
 * - 仅作用于更地理的世界；关闭配置或原版世界完全走原版色。
 */
public final class FoliageSeasonColors {
    private FoliageSeasonColors() {}

    private static boolean registered = false;
    // 缓存季节偏移向量（按 1°纬度桶 × 0.5 天桶 计算一次，渲染期零开销）
    private static double cachedCL = -1, cachedSP = -1, cachedYD = -1;
    private static long cachedBucket = Long.MIN_VALUE;
    private static int[] cacheKeyLat = new int[360];      // key: (int)((lat+90)*2) -> index
    private static float[][] cacheTint = new float[360][3]; // R,G,B 倍率

    public static void register() {
        if (registered) return;
        registered = true;

        BlockColorProvider oakDelegate = ColorProviderRegistry.BLOCK.get(Blocks.OAK_LEAVES);
        BlockColorProvider birchDelegate = ColorProviderRegistry.BLOCK.get(Blocks.BIRCH_LEAVES);
        BlockColorProvider jungleDelegate = ColorProviderRegistry.BLOCK.get(Blocks.JUNGLE_LEAVES);
        BlockColorProvider darkDelegate = ColorProviderRegistry.BLOCK.get(Blocks.DARK_OAK_LEAVES);
        BlockColorProvider spruceDelegate = ColorProviderRegistry.BLOCK.get(Blocks.SPRUCE_LEAVES);
        BlockColorProvider cherryDelegate = ColorProviderRegistry.BLOCK.get(Blocks.CHERRY_LEAVES);

        ColorProviderRegistry.BLOCK.register(providerWrapper(oakDelegate, LeafType.BROADLEAF),
                Blocks.OAK_LEAVES, Blocks.AZALEA_LEAVES, Blocks.FLOWERING_AZALEA_LEAVES);
        if (birchDelegate != null) ColorProviderRegistry.BLOCK.register(providerWrapper(birchDelegate, LeafType.BIRCH), Blocks.BIRCH_LEAVES);
        if (jungleDelegate != null) ColorProviderRegistry.BLOCK.register(providerWrapper(jungleDelegate, LeafType.TROPICAL), Blocks.JUNGLE_LEAVES, Blocks.MANGROVE_LEAVES);
        if (darkDelegate != null) ColorProviderRegistry.BLOCK.register(providerWrapper(darkDelegate, LeafType.DARK), Blocks.DARK_OAK_LEAVES);
        if (spruceDelegate != null) ColorProviderRegistry.BLOCK.register(providerWrapper(spruceDelegate, LeafType.EVERGREEN), Blocks.SPRUCE_LEAVES);
        if (cherryDelegate != null) ColorProviderRegistry.BLOCK.register(providerWrapper(cherryDelegate, LeafType.CHERRY), Blocks.CHERRY_LEAVES);
    }

    private enum LeafType { BROADLEAF, BIRCH, TROPICAL, DARK, EVERGREEN, CHERRY }

    private static BlockColorProvider providerWrapper(BlockColorProvider delegate, LeafType type) {
        return (state, view, pos, tintIndex) -> {
            int base = delegate != null ? delegate.getColor(state, view, pos, tintIndex) : 0x59AE30;
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc == null || mc.world == null || !GeoConfig.get().foliageSeasonColorsEnabled) return base;
            if (pos == null || mc.world.getDimension().hasCeiling() && mc.world.getRegistryKey() != net.minecraft.world.World.OVERWORLD) return base;
            // 只在更地理主世界生效：判断生成器是否为 GeoChunkGenerator
            try {
                if (mc.getServer() != null && mc.getServer().getOverworld() != null) {
                    if (!(mc.getServer().getOverworld().getChunkManager().getChunkGenerator() instanceof dev.geow.worldgen.chunk.GeoChunkGenerator)) return base;
                } else if (GeoClientState.getActiveOrNull() == null) {
                    return base;
                }
            } catch (Throwable t) { return base; }

            GeoWorldParams p = GeoClientState.get();
            long tod = mc.world.getTimeOfDay();
            double doy = ((tod / 24000.0) % p.yearDays + p.yearDays) % p.yearDays;
            int bx = pos.getX(), bz = pos.getZ();
            double lat = LatitudeMath.latitudeDeg(bz, p.cycleL, p.zOffset());

            int latBucket = (int) ((lat + 90.0) * 2.0); // 0.5° 一档
            if (latBucket < 0 || latBucket >= 360) latBucket = Math.max(0, Math.min(359, latBucket));
            long bucket = (long) (doy * 2); // 半天一档
            if (cachedCL != p.cycleL || cachedSP != p.spawnLatDeg || cachedYD != p.yearDays || bucket != cachedBucket) {
                cachedCL = p.cycleL; cachedSP = p.spawnLatDeg; cachedYD = p.yearDays; cachedBucket = bucket;
                java.util.Arrays.fill(cacheKeyLat, -1);
            }
            float[] tint;
            if (cacheKeyLat[latBucket] == latBucket) {
                tint = cacheTint[latBucket];
            } else {
                tint = computeTintMultiplier(lat, doy, p.yearDays, type);
                cacheTint[latBucket] = tint;
                cacheKeyLat[latBucket] = latBucket;
            }
            int r = clamp255(((base >> 16) & 0xFF) * tint[0]);
            int g = clamp255(((base >> 8) & 0xFF) * tint[1]);
            int b = clamp255((base & 0xFF) * tint[2]);
            return (r << 16) | (g << 8) | b;
        };
    }

    /** 纯函数：给定纬度、年内日与叶类型返回 RGB 倍率（供单测与渲染共用）。 */
    public static float[] computeTintMultiplier(double lat, double doy, double yearDays, String typeName) {
        LeafType type;
        try { type = LeafType.valueOf(typeName); } catch (Throwable t) { type = LeafType.BROADLEAF; }
        return computeTintMultiplier(lat, doy, yearDays, type);
    }

    private static float[] computeTintMultiplier(double lat, double doy, double yearDays, LeafType type) {
        // 当地年内日（北半球春分 doy=0、夏 doy=24、秋 doy=48、冬 doy=72）
        double localDoy = lat >= 0 ? doy : (doy + yearDays * 0.5) % yearDays;
        double u = (localDoy % yearDays) / yearDays; // 0..1

        if (type == LeafType.EVERGREEN) {
            // 针叶常绿：冬季略深冷，春夏略鲜亮
            double winter = Math.max(0, -Math.cos(2 * Math.PI * u)); // 冬至 u=0.75 → cos(1.5π)=0；改锚点：
            winter = Math.max(0, Math.cos(2 * Math.PI * (u - 0.75)));
            return new float[]{(float) (1.0 - 0.14 * winter), (float) (1.0 - 0.06 * winter), (float) (1.0 + 0.06 * winter)};
        }

        // 季节权重（连续平滑）
        double spring = gaussCyclic(u, 0.14, 0.09); // 春
        double summer = gaussCyclic(u, 0.33, 0.11); // 夏
        double autumn = gaussCyclic(u, 0.61, 0.085); // 深秋橙红（秋分 0.5 后 0.55~0.7）
        double winter = gaussCyclic(u, 0.80, 0.09); // 冬季灰褐
        double norm = spring + summer + autumn + winter + 1e-6;
        spring /= norm; summer /= norm; autumn /= norm; winter /= norm;

        float rM, gM, bM;
        if (type == LeafType.TROPICAL) {
            // 热带季相弱：雨季翠绿、相对干季略偏黄绿
            rM = (float) (0.96 + 0.12 * autumn);
            gM = (float) (1.0 - 0.05 * winter);
            bM = (float) (0.96 - 0.06 * autumn);
        } else if (type == LeafType.BIRCH) {
            // 桦木秋为纯正金黄
            rM = (float) (1.05 * spring + 0.95 * summer + 1.95 * autumn + 1.25 * winter);
            gM = (float) (1.22 * spring + 1.02 * summer + 1.48 * autumn + 1.00 * winter);
            bM = (float) (0.85 * spring + 0.85 * summer + 0.45 * autumn + 0.85 * winter);
        } else if (type == LeafType.DARK) {
            // 深色橡木秋色偏深酒红/赭石
            rM = (float) (1.0 * spring + 1.0 * summer + 1.65 * autumn + 1.05 * winter);
            gM = (float) (1.15 * spring + 1.0 * summer + 0.82 * autumn + 0.85 * winter);
            bM = (float) (0.9 * spring + 0.95 * summer + 0.42 * autumn + 0.8 * winter);
        } else if (type == LeafType.CHERRY) {
            // 樱花叶春天偏粉绿、秋天橙褐
            rM = (float) (1.45 * spring + 1.0 * summer + 1.5 * autumn + 1.0 * winter);
            gM = (float) (1.05 * spring + 1.0 * summer + 0.95 * autumn + 0.9 * winter);
            bM = (float) (1.15 * spring + 0.95 * summer + 0.6 * autumn + 0.95 * winter);
        } else {
            // 普通温带阔叶（橡木）：春嫩绿黄、夏深绿、秋橙红、冬灰褐
            rM = (float) (1.08 * spring + 0.86 * summer + 1.85 * autumn + 1.12 * winter);
            gM = (float) (1.20 * spring + 1.02 * summer + 1.15 * autumn + 0.92 * winter);
            bM = (float) (0.82 * spring + 0.88 * summer + 0.42 * autumn + 0.85 * winter);
        }
        return new float[]{rM, gM, bM};
    }

    private static double gaussCyclic(double u, double center, double sigma) {
        double d = Math.abs(u - center);
        d = Math.min(d, 1.0 - d);
        return Math.exp(-(d * d) / (2 * sigma * sigma));
    }

    private static int clamp255(double v) { return (int) Math.max(0, Math.min(255, Math.round(v))); }
}
