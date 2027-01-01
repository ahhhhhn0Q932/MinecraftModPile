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

    public static int[] heightMapForStatic(ChunkPos cp, long seed, int minY, int maxY) {
        long key = cp.toLong() * 31L + maxY;
        int[] arr = HEIGHT_CACHE.get(key);
        if (arr != null) return arr;
        int[] fresh = new int[256];
        double[][] raw = new double[20][20];
        int minXI = cp.x * 16 - 2, minZI = cp.z * 16 - 2;
        for (int r = 0; r < 20; r++) {
            for (int c = 0; c < 20; c++) {
                raw[r][c] = GeoHeightMath.surfaceHeight(minXI + c, minZI + r, seed, minY, maxY, 0.45);
            }
        }
        for (int dz = 0; dz < 16; dz++) {
            for (int dx = 0; dx < 16; dx++) {
                int rr = dz + 2, cc = dx + 2;
                double h = (raw[rr][cc] * 4.0
                        + (raw[rr - 1][cc] + raw[rr + 1][cc] + raw[rr][cc - 1] + raw[rr][cc + 1]) * 2.0
                        + (raw[rr - 1][cc - 1] + raw[rr - 1][cc + 1] + raw[rr + 1][cc - 1] + raw[rr + 1][cc + 1])) / 16.0;
                double micro = dev.geow.geo.GeoHashes.fbm2((minXI + dx) * 0.11, (minZI + dz) * 0.11, seed + 501L, 2) * 2.6;
                fresh[dz * 16 + dx] = (int) Math.round(h + micro);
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
        long seed = dev.geow.worldgen.GeoSeedHolder.getSeed();
        if (seed == 0L) seed = 20270101L; // 兜底防种子未绑定
        int minY = chunk.getBottomY();
        int maxY = chunk.getTopY() - 4;
        int seaY = getSeaLevel();
        int[] hs = heightMapForStatic(chunk.getPos(), seed, minY + 6, maxY);

        BlockState stone = Blocks.STONE.getDefaultState();
        BlockState water = Blocks.WATER.getDefaultState();
        BlockState bedrock = Blocks.BEDROCK.getDefaultState();
        BlockState deepslate = Blocks.DEEPSLATE.getDefaultState();
        BlockState dirt = Blocks.DIRT.getDefaultState();
        BlockState grass = Blocks.GRASS_BLOCK.getDefaultState();
        BlockState sand = Blocks.SAND.getDefaultState();
        BlockState sandstone = Blocks.SANDSTONE.getDefaultState();
        BlockState gravel = Blocks.GRAVEL.getDefaultState();
        BlockState air = Blocks.AIR.getDefaultState();

        // 先根据区块 4 个中心点群系判定主要地貌倾向（荒漠/海边沙地/苔原）
        int[] surfTopKind = new int[256]; // 0=草皮, 1=沙+砂岩, 2=沙砾海底, 3=雪原, 4=苔原苔藓, 5=裸岩
        for (int dz = 0; dz < 16; dz++) {
            for (int dx = 0; dx < 16; dx++) {
                int i = dz * 16 + dx;
                int h = hs[i];
                surfTopKind[i] = 0;
                if (h < seaY - 2) surfTopKind[i] = 2;
                else if (h <= seaY + 1) surfTopKind[i] = 1;
            }
        }
        // 查询群系容器（在 populateBiomes 阶段可能还没写，故用噪声纯函数粗判荒漠/苔原保持一致）
        for (int dz = 0; dz < 16; dz++) {
            for (int dx = 0; dx < 16; dx++) {
                int i = dz * 16 + dx;
                int wx = chunk.getPos().getStartX() + dx;
                int wz = chunk.getPos().getStartZ() + dz;
                double lat = dev.geow.geo.LatitudeMath.latitudeDeg(wz, 240000.0, 17591.8666);
                double a = Math.abs(lat);
                if (surfTopKind[i] == 0) {
                    // 副热带高压干旱核心与极地冰原快速预分类（真正精细顶面在 buildSurface 阶段按实际群系精修）
                    if (a >= 58 && a < 66) surfTopKind[i] = 4;
                    else if (a > 70) surfTopKind[i] = 3;
                }
            }
        }

        ChunkSection[] sections = chunk.getSectionArray();
        int bottomSection = chunk.getBottomSectionCoord();
        Heightmap hmOcean = chunk.getHeightmap(Heightmap.Type.OCEAN_FLOOR_WG);
        Heightmap hmWorld = chunk.getHeightmap(Heightmap.Type.WORLD_SURFACE_WG);

        for (int si = 0; si < sections.length; si++) {
            ChunkSection sec = sections[si];
            int secY = (bottomSection + si) * 16;
            for (int y = 0; y < 16; y++) {
                int wy = secY + y;
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        int idx = z * 16 + x;
                        int h = hs[idx];
                        BlockState st;
                        if (wy <= minY + 1) st = bedrock;
                        else if (wy <= h) {
                            int depth = h - wy; // 距该列顶面的深度
                            if (depth == 0) {
                                // 顶层地表方块（第一刻就铺对！）
                                switch (surfTopKind[idx]) {
                                    case 1: st = sand; break;
                                    case 2: st = (((x * 31 + z * 17) & 3) == 0) ? gravel : dirt; break;
                                    case 3: st = grass; break;
                                    case 4: st = (((x + z) & 1) == 0) ? Blocks.PODZOL.getDefaultState() : Blocks.COARSE_DIRT.getDefaultState(); break;
                                    default: st = grass; break;
                                }
                            } else if (depth <= 3) {
                                st = (surfTopKind[idx] == 1) ? (depth == 3 ? sandstone : sand) : dirt;
                            } else {
                                st = (wy < 0 && depth > 14) ? deepslate : stone;
                            }
                        } else if (wy < seaY) st = water;
                        else st = air;

                        if (!st.isAir()) {
                            sec.setBlockState(x, y, z, st, false);
                            hmOcean.trackUpdate(x, wy, z, st);
                            hmWorld.trackUpdate(x, wy, z, st);
                        }
                    }
                }
            }
        }
        return CompletableFuture.completedFuture(chunk);
    }

    @Override
    public int getHeight(int x, int z, Heightmap.Type heightmap, HeightLimitView world, NoiseConfig noiseConfig) {
        int minY = world.getBottomY();
        int maxY = Math.min(minY + world.getHeight() - 2, 306);
        ChunkPos cp = new ChunkPos(x >> 4, z >> 4);
        int[] hs = heightMapForStatic(cp, dev.geow.worldgen.GeoSeedHolder.getSeed(), minY + 6, maxY);
        return hs[(z & 15) * 16 + (x & 15)] + 1; // 高度图约定返回顶面第一个空气格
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
        var worldProps = dev.geow.world.GeoClientWorldCache.paramsForCurrentWorld();
        int minY = chunk.getBottomY(), maxY = Math.min(chunk.getTopY() - 2, 310);
        int[] hs = heightMapForStatic(chunk.getPos(), dev.geow.worldgen.GeoSeedHolder.getSeed(), minY + 6, maxY);
        SurfaceDecorator.applyExact(chunk, hs, dev.geow.worldgen.GeoSeedHolder.getSeed(),
                worldProps.cycleL, worldProps.zOffset(), getSeaLevel());
    }

    /** 各区块的真实地表高度缓存（供 carve 判断保护壳深度用） */
    public static final java.util.Map<Long, int[]> SURFACE_HEIGHTS_FOR_CARVE = new java.util.concurrent.ConcurrentHashMap<>();

    @Override
    public void carve(ChunkRegion chunkRegion, long seed, NoiseConfig noiseConfig, BiomeAccess world,
                      StructureAccessor structureAccessor, Chunk chunk, GenerationStep.Carver carverStep) {
        // 原版 carve 按原版噪声高度掏洞，会在我们的高山上切出巨型天坑/大裂谷，还会把村庄地基掏空悬在半空。
        // 解决：先记录 carve 前的各列顶面高度，让 delegateNoise 照常执行原版 carving（保留地下洞穴/深暗之域），
        // carve 结束后把「地表保护壳内（距列顶面 20 格以内）」被挖掉的方块恢复为石头/水体（非海平面以下水体区域不恢复水而是填石护坡）！
        int bottomY = chunk.getBottomY();
        int[] tops = new int[256];
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                int t = heightMapForStatic(chunk.getPos(), seed, bottomY + 6, 310)[z * 16 + x] + 1;
                tops[z * 16 + x] = t;
            }
        }
        delegateNoise.carve(chunkRegion, seed, noiseConfig, world, structureAccessor, chunk, carverStep);

        BlockPos.Mutable pos = new BlockPos.Mutable();
        int chunkMinX = chunk.getPos().getStartX();
        int chunkMinZ = chunk.getPos().getStartZ();
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                int topY = tops[z * 16 + x];
                // 对「海底」不填海（海沟水体保留）；只保护高于海平面以上的陆地表层保护壳
                int protectStart = Math.max(getSeaLevel() + 1, topY - 32);
                if (topY <= getSeaLevel() + 2) continue; // 海岸沙滩/浅水不强行回填
                for (int y = Math.max(bottomY + 2, protectStart); y <= topY - 1; y++) {
                    pos.set(chunkMinX + x, y, chunkMinZ + z);
                    BlockState cur = chunk.getBlockState(pos);
                    if (cur.isAir() || cur.getFluidState().isIn(net.minecraft.registry.tag.FluidTags.LAVA)) {
                        // 仅恢复我们原来填的石头或深层深板岩，不覆盖非本类写入的结构方块
                        BlockState restore = (y < 0 && y < topY - 14) ? Blocks.DEEPSLATE.getDefaultState() : Blocks.STONE.getDefaultState();
                        chunk.setBlockState(pos, restore, false);
                    }
                }
            }
        }
    }

    @Override
    public CompletableFuture<Chunk> populateBiomes(java.util.concurrent.Executor executor, NoiseConfig noiseConfig,
                                                   Blender blender, StructureAccessor structureAccessor, Chunk chunk) {
        return delegateNoise.populateBiomes(executor, noiseConfig, blender, structureAccessor, chunk);
    }



    @Override
    public void setStructureStarts(net.minecraft.registry.DynamicRegistryManager registryManager,
                                   net.minecraft.world.gen.chunk.placement.StructurePlacementCalculator placementCalculator,
                                   StructureAccessor structureAccessor, Chunk chunk,
                                   net.minecraft.structure.StructureTemplateManager structureTemplateManager) {
        // 地形适配：若该区块地表过于陡峭（相邻 16 格高差 > 18 格断崖），减少/取消在此区块生成大型地表结构（村庄等）
        int minY = chunk.getBottomY();
        int[] hs = heightMapForStatic(chunk.getPos(), dev.geow.worldgen.GeoSeedHolder.getSeed(), minY + 6, 306);
        int minH = Integer.MAX_VALUE, maxH = Integer.MIN_VALUE;
        for (int i = 0; i < hs.length; i++) {
            minH = Math.min(minH, hs[i]);
            maxH = Math.max(maxH, hs[i]);
        }
        int span = maxH - minH;
        // 统计区块内高于海平面的陆地比例，海底或半淹区块不产生水上村庄
        int landCols = 0;
        for (int h : hs) if (h > getSeaLevel()) landCols++;

        // 基类 super.setStructureStarts 会计算所有结构，我们先在极陡或水域区块临时屏蔽村庄（通过 StructureAccessor 上下文不可改列表，
        // 改用最稳的地基加固 + 结构后地表平整）：直接生成结构，但在结构之后填充悬空地基与削平基座凸起
        super.setStructureStarts(registryManager, placementCalculator, structureAccessor, chunk, structureTemplateManager);
    }

    @Override
    public void generateFeatures(net.minecraft.world.StructureWorldAccess world, Chunk chunk, StructureAccessor structureAccessor) {
        super.generateFeatures(world, chunk, structureAccessor);", chunk.getPos()); }
        // 1) 结构地基加固与地形平整（消除悬空房子、坡地半埋房屋）
        StructureFoundationFixer.stabilizeStructures(world, chunk, structureAccessor, getSeaLevel());
        // 2) 非自然深坑/涌泉封口
        SurfaceHoleSealer.sealUnnaturalPits(world, chunk, dev.geow.worldgen.GeoSeedHolder.getSeed(), getSeaLevel());
        // 3) 气候带林木生成
        dev.geow.worldgen.chunk.ForestTreeDecorator.generateForestTrees(world, chunk, dev.geow.worldgen.GeoSeedHolder.getSeed());
    }

    @Override
    public void populateEntities(net.minecraft.world.ChunkRegion region) {
        delegateNoise.populateEntities(region);
    }

    @Override
    public void getDebugHudText(List<String> debugInfo, NoiseConfig noiseConfig, BlockPos blockPos) {
        debugInfo.add("GeographicWorld 板块骨架地形生成中");
        delegateNoise.getDebugHudText(debugInfo, noiseConfig, blockPos);
    }


    private static java.util.concurrent.Executor directExec() { return Runnable::run; }
}
