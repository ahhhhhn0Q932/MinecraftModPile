package dev.oox.seed;

import dev.oox.data.OreKind;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.registry.entry.RegistryEntryList;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.random.ChunkRandom;
import net.minecraft.util.math.random.Random;
import net.minecraft.util.math.random.RandomSeed;
import net.minecraft.util.math.random.Xoroshiro128PlusPlusRandom;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.GenerationSettings;
import net.minecraft.world.biome.source.BiomeCoords;
import net.minecraft.world.gen.GenerationStep;
import net.minecraft.world.gen.chunk.ChunkGenerator;
import net.minecraft.world.gen.chunk.NoiseChunkGenerator;
import net.minecraft.world.gen.feature.OreFeatureConfig;
import net.minecraft.world.gen.feature.PlacedFeature;
import net.minecraft.world.gen.feature.util.PlacedFeatureIndexer;
import net.minecraft.world.gen.noise.NoiseConfig;

import dev.oox.mixin.ChunkGeneratorAccessor;
import dev.oox.data.ChunkOreData;

/**
 * 种子预测引擎：
 * 按原版 ChunkGenerator.generateFeatures 的种子派生与放置顺序，
 * 用虚拟世界（简化地形 + 深板岩规则）模拟 UNDERGROUND_ORES 步骤中的矿类特征，
 * 输出目标区块的预测矿点。
 *
 * 说明与限制：
 * - 只处理原版 NoiseChunkGenerator（超平坦/自定义生成器不预测）。
 * - 洞穴雕刻（carver）不模拟，因此依赖空气暴露的矿（如 discardOnAirChance=1 的
 *   diamond_buried / lapis_buried）在洞穴附近可能与实际有差异。
 * - 跨区块的方块状态交互做了简化：每个源区块独立模拟，只收集写入目标区块的矿点。
 * - 只读取真实注册表（单人取集成服务端真实生成器；多人用内置原版默认注册表 + 手动种子）。
 */
public final class SeedOrePredictor {

    private SeedOrePredictor() {}

    private static final Identifier DEEPSLATE_DERIVER = new Identifier("minecraft", "deepslate");

    /** 每个世界上下文的缓存（群系源+生成器+噪声配置+地形列）。 */
    public static final class Session {
        public final SeedContextResolver.Context ctx;
        public final SeedGeneratorContext gen;
        public final ChunkGenerator generator;
        public final NoiseConfig noiseConfig;
        public final int minY;
        public final int maxY;
        private List<PlacedFeatureIndexer.IndexedFeatures> indexed;
        private final Map<Long, Set<RegistryEntry<Biome>>> chunkBiomeCache = new HashMap<>();

        public Session(SeedContextResolver.Context ctx) {
            this.ctx = ctx;
            this.gen = new SeedGeneratorContext(ctx);
            this.generator = ctx.generator;
            this.noiseConfig = ctx.noiseConfig;
            this.minY = ctx.generator.getMinimumY();
            this.maxY = ctx.generator.getMinimumY() + ctx.generator.getWorldHeight() - 1;
        }

        @SuppressWarnings("unchecked")
        private List<PlacedFeatureIndexer.IndexedFeatures> indexedFeatures() {
            if (indexed == null) {
                indexed = ((ChunkGeneratorAccessor) generator).oox$indexedFeatures().get();
            }
            return indexed;
        }

        /** 单个区块（4×4×世界高度的群系网格）内出现的群系集合，按区块缓存。 */
        Set<RegistryEntry<Biome>> biomesOfChunk(int cx, int cz) {
            long key = ChunkPos.toLong(cx, cz);
            Set<RegistryEntry<Biome>> set = chunkBiomeCache.get(key);
            if (set != null) return set;
            set = new HashSet<>();
            int minBy = BiomeCoords.fromBlock(minY);
            int maxBy = BiomeCoords.fromBlock(maxY);
            int bx0 = BiomeCoords.fromBlock(cx << 4);
            int bz0 = BiomeCoords.fromBlock(cz << 4);
            int bx1 = BiomeCoords.fromBlock((cx << 4) + 15);
            int bz1 = BiomeCoords.fromBlock((cz << 4) + 15);
            for (int bx = bx0; bx <= bx1; bx++) {
                for (int bz = bz0; bz <= bz1; bz++) {
                    for (int by = minBy; by <= maxBy; by++) {
                        set.add(gen.biomeAtCell(bx, by, bz));
                    }
                }
            }
            chunkBiomeCache.put(key, set);
            return set;
        }

        public void clearCaches() {
            chunkBiomeCache.clear();
            gen.clearTopCache();
        }
    }

    /**
     * 预测目标区块：需要模拟目标区块及其 8 个邻居（原版特征可写入半径 1 的相邻区块）。
     */
    public static ChunkOreData predict(Session session, int targetCx, int targetCz, boolean[] enabledKinds) {
        long chunkPos = ChunkPos.toLong(targetCx, targetCz);
        EnumMap<OreKind, List<ChunkOreData.OrePos>> byKind = new EnumMap<>(OreKind.class);

        if (!(session.generator instanceof NoiseChunkGenerator)) {
            return new ChunkOreData(chunkPos, byKind);
        }

        Set<Long> seen = new HashSet<>();
        for (int ox = targetCx - 1; ox <= targetCx + 1; ox++) {
            for (int oz = targetCz - 1; oz <= targetCz + 1; oz++) {
                simulateOrigin(session, ox, oz, targetCx, targetCz, enabledKinds, byKind, seen);
            }
        }
        return new ChunkOreData(chunkPos, byKind);
    }

    private static void simulateOrigin(Session session, int originCx, int originCz,
                                       int targetCx, int targetCz, boolean[] enabledKinds,
                                       EnumMap<OreKind, List<ChunkOreData.OrePos>> out,
                                       Set<Long> seen) {
        // 1) 3×3 邻域群系集合（原版 ChunkGenerator.generateFeatures）
        Set<RegistryEntry<Biome>> biomes = new HashSet<>();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                biomes.addAll(session.biomesOfChunk(originCx + dx, originCz + dz));
            }
        }
        biomes.retainAll(session.generator.getBiomeSource().getBiomes());
        if (biomes.isEmpty()) return;

        // 2) UNDERGROUND_ORES 步骤的全局索引特征列表
        List<PlacedFeatureIndexer.IndexedFeatures> indexed = session.indexedFeatures();
        int step = GenerationStep.Feature.UNDERGROUND_ORES.ordinal();
        if (indexed == null || step >= indexed.size()) return;
        PlacedFeatureIndexer.IndexedFeatures stepFeatures = indexed.get(step);
        int n = stepFeatures.features().size();

        // 3) 该步骤中本 3×3 群系集合允许的特征
        boolean[] used = new boolean[n];
        for (RegistryEntry<Biome> biome : biomes) {
            GenerationSettings gs = session.generator.getGenerationSettings(biome);
            List<RegistryEntryList<PlacedFeature>> lists = gs.getFeatures();
            if (step >= lists.size()) continue;
            for (RegistryEntry<PlacedFeature> entry : lists.get(step)) {
                PlacedFeature pf = entry.value();
                int idx = indexOf(stepFeatures, pf);
                if (idx >= 0 && idx < n) used[idx] = true;
            }
        }

        // 4) 种子派生
        ChunkRandom chunkRandom = new ChunkRandom(new Xoroshiro128PlusPlusRandom(RandomSeed.getSeed()));
        int originX = originCx << 4;
        int originZ = originCz << 4;
        long populationSeed = chunkRandom.setPopulationSeed(session.ctx.seed, originX, originZ);
        int bottomY = session.generator.getMinimumY();

        VirtualWorld world = new VirtualWorld(session, originCx, originCz);

        // 5) 按全局索引顺序模拟（与 generateFeatures 的 intSet 排序一致）
        for (int idx = 0; idx < n; idx++) {
            if (!used[idx]) continue;
            PlacedFeature pf = stepFeatures.features().get(idx);
            OreKind kind = PlacedFeatureSimulator.oreKindOf(pf);
            OreFeatureConfig cfg = PlacedFeatureSimulator.oreConfigOf(pf);
            if (kind == null || cfg == null) continue; // 非矿类（underwater_magma / disk 等）跳过

            chunkRandom.setDecoratorSeed(populationSeed, idx, step);
            if (!PlacedFeatureSimulator.usesOnlySupportedModifiers(pf)) {
                // 含未知修饰器的矿类特征无法精确模拟；跳过（可能漏掉该矿）。
                continue;
            }
            boolean scattered = PlacedFeatureSimulator.isScattered(pf);
            boolean enabled = enabledKinds[kind.ordinal()];
            PlacedFeatureSimulator.forEachPosition(session.gen, session.generator, pf, chunkRandom,
                    originX, bottomY, originZ, pos -> {
                        if (scattered) {
                            VeinSimulator.generateScattered(world, chunkRandom, pos[0], pos[1], pos[2], cfg);
                        } else {
                            VeinSimulator.generateOre(world, chunkRandom, pos[0], pos[1], pos[2], cfg);
                        }
                    });
        }

        // 6) 收集写入目标区块且被启用的矿点
        world.collectInto(out, seen, targetCx, targetCz, enabledKinds);
    }

    private static int indexOf(PlacedFeatureIndexer.IndexedFeatures stepFeatures, PlacedFeature pf) {
        try {
            int idx = stepFeatures.indexMapping().applyAsInt(pf);
            if (idx >= 0 && idx < stepFeatures.features().size()
                    && stepFeatures.features().get(idx) == pf) {
                return idx;
            }
        } catch (Throwable ignored) {
        }
        List<PlacedFeature> list = stepFeatures.features();
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i) == pf) return i;
        }
        return -1;
    }

    /**
     * 虚拟世界：简化地形（按高度近似为石头/深板岩/水/空气）+ 特征写入覆盖。
     */
    static final class VirtualWorld implements VeinSimulator.World {
        private final Session session;
        private final int originCx;
        private final int originCz;
        private final boolean nether;
        private final Map<Long, BlockState> overrides = new HashMap<>();
        private final Map<Long, BlockState> placedOres = new HashMap<>();

        VirtualWorld(Session session, int originCx, int originCz) {
            this.session = session;
            this.originCx = originCx;
            this.originCz = originCz;
            this.nether = session.ctx.nether;
        }

        @Override
        public BlockState getState(int x, int y, int z) {
            long key = BlockPos.asLong(x, y, z);
            BlockState st = overrides.get(key);
            if (st != null) return st;
            return terrainState(x, y, z);
        }

        @Override
        public void setState(int x, int y, int z, BlockState state) {
            long key = BlockPos.asLong(x, y, z);
            overrides.put(key, state);
            OreKind kind = OreKind.of(state.getBlock());
            if (kind != null) placedOres.put(key, state);
        }

        private BlockState terrainState(int x, int y, int z) {
            if (isOutOfHeightLimit(y)) return Blocks.AIR.getDefaultState();
            int top = session.gen.topY(x, z);
            if (y > top) {
                int sea = session.generator.getSeaLevel();
                if (!nether && y <= sea) return Blocks.WATER.getDefaultState();
                return Blocks.AIR.getDefaultState();
            }
            if (nether) return Blocks.NETHERRACK.getDefaultState();
            // 深板岩垂直渐变：y<=0 必为深板岩；y>=8 必为石头；其间随机
            if (y <= 0) return Blocks.DEEPSLATE.getDefaultState();
            if (y >= 8) return Blocks.STONE.getDefaultState();
            double d = MathHelper.map(y, 0, 8, 1.0, 0.0);
            Random r = session.noiseConfig.getOrCreateRandomDeriver(DEEPSLATE_DERIVER).split(x, y, z);
            if (r.nextFloat() < d) return Blocks.DEEPSLATE.getDefaultState();
            return Blocks.STONE.getDefaultState();
        }

        @Override
        public boolean isOutOfHeightLimit(int y) {
            return y < session.minY || y > session.maxY;
        }

        @Override
        public boolean isValidForSetBlock(int x, int y, int z) {
            int cx = x >> 4;
            int cz = z >> 4;
            return Math.abs(cx - originCx) <= 1 && Math.abs(cz - originCz) <= 1
                    && y >= session.minY && y <= session.maxY;
        }

        @Override
        public boolean sectionExists(int y) {
            return y >= session.minY && y <= session.maxY;
        }

        @Override
        public int getTopY(int x, int z) {
            return session.gen.topY(x, z);
        }

        void collectInto(EnumMap<OreKind, List<ChunkOreData.OrePos>> out, Set<Long> seen,
                         int targetCx, int targetCz, boolean[] enabledKinds) {
            int tx0 = targetCx << 4;
            int tz0 = targetCz << 4;
            for (Map.Entry<Long, BlockState> e : placedOres.entrySet()) {
                long key = e.getKey();
                int x = BlockPos.unpackLongX(key);
                int y = BlockPos.unpackLongY(key);
                int z = BlockPos.unpackLongZ(key);
                if ((x >> 4) != targetCx || (z >> 4) != targetCz) continue;
                if (x < tx0 || x > tx0 + 15 || z < tz0 || z > tz0 + 15) continue;
                OreKind kind = OreKind.of(e.getValue().getBlock());
                if (kind == null || !enabledKinds[kind.ordinal()]) continue;
                if (!seen.add(key)) continue;
                out.computeIfAbsent(kind, k -> new ArrayList<>())
                        .add(new ChunkOreData.OrePos(x, y, z, kind));
            }
        }
    }
}
