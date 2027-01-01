package dev.geow.worldgen.chunk;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.ChunkRegion;
import net.minecraft.world.HeightLimitView;
import net.minecraft.world.Heightmap;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.GenerationSettings;
import net.minecraft.world.biome.source.BiomeAccess;
import net.minecraft.world.biome.source.BiomeSource;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.gen.GenerationStep;
import net.minecraft.world.gen.HeightContext;
import net.minecraft.world.gen.StructureAccessor;
import net.minecraft.world.gen.chunk.Blender;
import net.minecraft.world.gen.chunk.ChunkGenerator;
import net.minecraft.world.gen.chunk.ChunkGeneratorSettings;
import net.minecraft.world.gen.chunk.NoiseChunkGenerator;
import net.minecraft.world.gen.chunk.VerticalBlockSample;
import net.minecraft.world.gen.noise.NoiseConfig;
import net.minecraft.world.biome.source.util.MultiNoiseUtil;
import dev.geow.geo.PlateMath;
import dev.geow.worldgen.biome.GeoBiomeSource;

/**
 * 地理区块生成器（Step 3 骨架版）：
 * - 骨架高度 H(x,z) 来自已验证板块模型（256 列缓存，极快），直接批量写入 PalettedContainer，避免原版高阶噪声重复计算；
 * - 地表规则 buildSurface、洞穴雕刻 carve、结构与生物群系 delegate 包装委托给内部原版 NoiseChunkGenerator 实例；
 * - 原版预设世界不经过本类 → 选原版「默认」世界类型即为 100% 原版世界生成。
 */
public class GeoChunkGenerator extends ChunkGenerator {

    public static final Codec<GeoChunkGenerator> CODEC = RecordCodecBuilder.create(inst -> inst.group(
            BiomeSource.CODEC.fieldOf("biome_source").forGetter(ChunkGenerator::getBiomeSource),
            net.minecraft.registry.entry.RegistryElementCodec.of(net.minecraft.registry.RegistryKeys.CHUNK_GENERATOR_SETTINGS, ChunkGeneratorSettings.CODEC).fieldOf("settings").forGetter(GeoChunkGenerator::getSettingsHolder)
    ).apply(inst, GeoChunkGenerator::new));

    private final RegistryEntry<ChunkGeneratorSettings> settingsHolder;

    /** 每个区块缓存的 16×16 高度数组 + 顶面温度（用于地表雪层微调） */
    private static final int HEIGHT_CACHE_MAX = 4096;
    private static final ConcurrentHashMap<Long, int[]> HEIGHT_CACHE = new ConcurrentHashMap<>();

    /** 内部原版噪声生成器：负责地表规则、雕刻、特征等标准环节 */
    private final NoiseChunkGenerator delegateNoise;

    public GeoChunkGenerator(BiomeSource biomeSource, RegistryEntry<ChunkGeneratorSettings> settings) {
        super(biomeSource);
        this.settingsHolder = settings;
        this.delegateNoise = new NoiseChunkGenerator(biomeSource, settings);
    }

    @Override
    protected Codec<? extends ChunkGenerator> getCodec() { return CODEC; }

    public RegistryEntry<ChunkGeneratorSettings> getSettingsHolder() { return settingsHolder; }


    @Override
    public int getMinimumY() { return delegateNoise.getMinimumY(); }

    @Override
    public int getWorldHeight() { return delegateNoise.getWorldHeight(); }

    @Override
    public int getSeaLevel() { return delegateNoise.getSeaLevel(); }

    private int[] heightMapFor(ChunkPos cp, long seed, int minY, int maxY) {
        long key = cp.toLong();
        int[] arr = HEIGHT_CACHE.get(key);
        if (arr != null) return arr;
        int[] fresh = new int[256];
        for (int dz = 0; dz < 16; dz++) {
            for (int dx = 0; dx < 16; dx++) {
                double h = GeoHeightMath.surfaceHeight(cp.x * 16 + dx, cp.z * 16 + dz, seed, minY, maxY, 0.45);
                fresh[dz * 16 + dx] = (int) Math.round(h);
            }
        }
        if (HEIGHT_CACHE.size() > HEIGHT_CACHE_MAX) {
            int excess = HEIGHT_CACHE.size() - HEIGHT_CACHE_MAX / 2;
            var it = HEIGHT_CACHE.keySet().iterator();
            while (it.hasNext() && excess-- > 0) { it.next(); it.remove(); }
        }
        HEIGHT_CACHE.put(key, fresh);
        return fresh;
    }

    @Override
    public CompletableFuture<Chunk> populateNoise(Executor executor, Blender blender, NoiseConfig noiseConfig,
                                                  StructureAccessor structureAccessor, Chunk chunk) {
        long seed = seedFromNoiseConfig(noiseConfig);
        int minY = chunk.getBottomY();
        int maxY = chunk.getTopY() - 2; // 不顶到最高格
        int seaY = getSeaLevel();
        int[] hs = heightMapFor(chunk.getPos(), seed, minY + 6, Math.min(maxY, getWorldHeight() + getMinimumY() - 2));

        BlockState stone = Blocks.STONE.getDefaultState();
        BlockState water = Blocks.WATER.getDefaultState();
        BlockState bedrock = Blocks.BEDROCK.getDefaultState();
        BlockState deepslate = Blocks.DEEPSLATE.getDefaultState();

        ChunkSection[] sections = chunk.getSectionArray();
        int bottomSection = chunk.getBottomSectionCoord();

        // 快速按段填充（16^3 网格，PalettedContainer 锁内批写）
        for (int si = 0; si < sections.length; si++) {
            ChunkSection sec = sections[si];
            int secY = (bottomSection + si) * 16;
            // 整段低于海平面最低海底且无地形：预先检查是否纯空
            int minCol = 999, maxCol = -999;
            for (int i = 0; i < 256; i++) { minCol = Math.min(minCol, hs[i]); maxCol = Math.max(maxCol, hs[i]); }
            if (maxCol < secY && seaY < secY) {
                sec.setBlockState(0, 0, 0, net.minecraft.block.Blocks.AIR.getDefaultState(), false); // touch to init
                continue;
            }
            for (int y = 0; y < 16; y++) {
                int wy = secY + y;
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        int h = hs[z * 16 + x];
                        BlockState st;
                        if (wy <= minY + 1) st = bedrock;
                        else if (wy <= h) st = (wy < 0 && wy < h - 12) ? deepslate : stone;
                        else if (wy < seaY) st = water;
                        else st = net.minecraft.block.Blocks.AIR.getDefaultState();
                        if (!st.isAir()) {
                            sec.setBlockState(x, y, z, st, false);
                            chunk.getHeightmap(Heightmap.Type.OCEAN_FLOOR_WG).trackUpdate(x, wy, z, st);
                            chunk.getHeightmap(Heightmap.Type.WORLD_SURFACE_WG).trackUpdate(x, wy, z, st);
                        }
                    }
                }
            }
        }

        // 让原版 Delegate 做群系填充（使用我们自己的 GeoBiomeSource）
        return CompletableFuture.completedFuture(chunk);
    }

    /** 从 NoiseConfig 或当前区块群系种子上下文解析世界种子 */
    private long seedFromNoiseConfig(NoiseConfig nc) {
        return dev.geow.worldgen.GeoSeedHolder.getSeed();
    }

    @Override
    public int getHeight(int x, int z, Heightmap.Type heightmap, HeightLimitView world, NoiseConfig noiseConfig) {
        int minY = world.getBottomY();
        int maxY = Math.min(minY + world.getHeight() - 2, 310);
        return (int) Math.round(GeoHeightMath.surfaceHeight(x, z, dev.geow.worldgen.GeoSeedHolder.getSeed(), minY + 6, maxY, 0.45)) + 1;
    }

    @Override
    public VerticalBlockSample getColumnSample(int x, int z, HeightLimitView world, NoiseConfig noiseConfig) {
        int bottomY = world.getBottomY();
        int height = world.getHeight();
        BlockState[] states = new BlockState[height];
        int h = getHeight(x, z, Heightmap.Type.OCEAN_FLOOR_WG, world, noiseConfig);
        int seaY = getSeaLevel();
        for (int i = 0; i < height; i++) {
            int y = bottomY + i;
            if (y <= bottomY + 1) states[i] = Blocks.BEDROCK.getDefaultState();
            else if (y <= h - 1) states[i] = (y < 0 && y < h - 12) ? Blocks.DEEPSLATE.getDefaultState() : Blocks.STONE.getDefaultState();
            else if (y < seaY) states[i] = Blocks.WATER.getDefaultState();
            else states[i] = Blocks.AIR.getDefaultState();
        }
        return new VerticalBlockSample(bottomY, states);
    }

    @Override
    public void buildSurface(ChunkRegion region, StructureAccessor structures, NoiseConfig noiseConfig, Chunk chunk) {
        delegateNoise.buildSurface(region, structures, noiseConfig, chunk);
        var worldProps = dev.geow.world.GeoClientWorldCache.paramsForCurrentWorld();
        SurfaceDecorator.apply(chunk, dev.geow.worldgen.GeoSeedHolder.getSeed(), worldProps.cycleL, worldProps.zOffset(), getSeaLevel());
    }


    @Override
    public void carve(ChunkRegion chunkRegion, long seed, NoiseConfig noiseConfig, BiomeAccess world,
                      StructureAccessor structureAccessor, Chunk chunk, GenerationStep.Carver carverStep) {
        delegateNoise.carve(chunkRegion, seed, noiseConfig, world, structureAccessor, chunk, carverStep);
    }

    @Override
    public CompletableFuture<Chunk> populateBiomes(java.util.concurrent.Executor executor, NoiseConfig noiseConfig,
                                                   Blender blender, StructureAccessor structureAccessor, Chunk chunk) {
        return delegateNoise.populateBiomes(executor, noiseConfig, blender, structureAccessor, chunk);
    }

    @Override
    public void populateEntities(ChunkRegion region) {
        delegateNoise.populateEntities(region);
    }

    @Override
    public void getDebugHudText(List<String> debugInfo, NoiseConfig noiseConfig, BlockPos blockPos) {
        debugInfo.add("GeographicWorld 板块骨架地形生成中");
        delegateNoise.getDebugHudText(debugInfo, noiseConfig, blockPos);
    }


    private static java.util.concurrent.Executor directExec() { return Runnable::run; }
}
