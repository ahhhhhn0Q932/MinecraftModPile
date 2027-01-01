package dev.geow.worldgen.chunk;

import java.util.Set;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.Heightmap;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.biome.Biome;
import dev.geow.geo.ClimateMath;
import dev.geow.geo.LatitudeMath;

/**
 * 地表薄层装饰器（与原版方块 100% 一致，零新方块）：
 * 在 buildSurface 完成后对每根柱子顶面补铺草皮/泥土层、沙滩、海底沉积物、恶地红层与高山积雪；
 * 同时对苔原（grove / snowy_plains 中寒带低纬度边缘）按地理设定薄层替换苔藓块与灰化土/粗泥土。
 */
public final class SurfaceDecorator {
    private SurfaceDecorator() {}

    private static final Set<String> NO_GRASS_BIOMES = Set.of(
            "desert", "badlands", "wooded_badlands", "eroded_badlands",
            "warm_ocean", "lukewarm_ocean", "ocean", "cold_ocean", "frozen_ocean",
            "deep_ocean", "deep_lukewarm_ocean", "deep_cold_ocean", "deep_frozen_ocean",
            "beach", "snowy_beach", "stony_shore", "river", "frozen_river",
            "stony_peaks", "jagged_peaks", "frozen_peaks");

    public static void apply(Chunk chunk, long seed, double cycleL, double zOffset, int seaLevel) {
        int startX = chunk.getPos().getStartX();
        int startZ = chunk.getPos().getStartZ();
        BlockPos.Mutable pos = new BlockPos.Mutable();

        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) {
                int wx = startX + dx, wz = startZ + dz;
                int topY = chunk.sampleHeightmap(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, dx, dz);
                if (topY <= chunk.getBottomY() + 3 || topY >= chunk.getTopY() - 2) continue;

                // 找顶面最后一个非空气且非水的方块
                int surfaceY = topY - 1;
                while (surfaceY > chunk.getBottomY() + 2) {
                    BlockState st = chunk.getBlockState(pos.set(wx, surfaceY, wz));
                    if (!st.isAir() && st.getFluidState().isEmpty()) break;
                    surfaceY--;
                }
                if (surfaceY < chunk.getBottomY() + 2) continue;

                // 取该列群系（通过 BiomeAccess 读区块容器已写入的群系）
                RegistryEntry<Biome> biomeEntry = chunk.getBiomeForNoiseGen(wx, surfaceY, wz);
                String key = biomeEntry.getKey().map(k -> k.getValue().getPath()).orElse("plains");

                double lat = LatitudeMath.latitudeDeg(wz, cycleL, zOffset);
                double doyApprox = 12.0; // 年均代表温度
                double altMeters = Math.max(0.0, (surfaceY - 64) * 16.0);
                double tempMean = ClimateMath.temperatureC(lat, doyApprox, 0.2, altMeters, 0);

                // 海底与河岸沙滩
                if (surfaceY < seaLevel - 1) {
                    // 按深度与纬度铺设沙、砂砾、黏土
                    boolean sandy = (key.contains("warm") || key.contains("lukewarm") || ((wx * 31 + wz * 17) & 3) != 0);
                    BlockState floor = sandy ? Blocks.SAND.getDefaultState() : Blocks.GRAVEL.getDefaultState();
                    chunk.setBlockState(pos.set(wx, surfaceY, wz), floor, false);
                    chunk.setBlockState(pos.set(wx, surfaceY - 1, wz), floor, false);
                    continue;
                }

                if (surfaceY < seaLevel + 2) {
                    // 岸线沙滩/砂砾带
                    BlockState beach = (tempMean > 2.0) ? Blocks.SAND.getDefaultState() : Blocks.GRAVEL.getDefaultState();
                    chunk.setBlockState(pos.set(wx, surfaceY, wz), beach, false);
                    chunk.setBlockState(pos.set(wx, surfaceY - 1, wz), beach, false);
                    continue;
                }

                // 恶地与荒漠类：保留原版地貌色（恶地红层砂岩）
                if (key.contains("badlands")) {
                    chunk.setBlockState(pos.set(wx, surfaceY, wz), Blocks.RED_TERRACOTTA.getDefaultState(), false);
                    for (int d = 1; d <= 3; d++) {
                        BlockState band = (d == 2) ? Blocks.ORANGE_TERRACOTTA.getDefaultState() : Blocks.TERRACOTTA.getDefaultState();
                        chunk.setBlockState(pos.set(wx, surfaceY - d, wz), band, false);
                    }
                    continue;
                }

                if (key.equals("desert")) {
                    for (int d = 0; d < 3; d++) chunk.setBlockState(pos.set(wx, surfaceY - d, wz), Blocks.SAND.getDefaultState(), false);
                    chunk.setBlockState(pos.set(wx, surfaceY - 3, wz), Blocks.SANDSTONE.getDefaultState(), false);
                    chunk.setBlockState(pos.set(wx, surfaceY - 4, wz), Blocks.SANDSTONE.getDefaultState(), false);
                    continue;
                }

                // 极高寒裸岩与积雪：温度极低或为冰封群系铺雪块/覆雪草方块
                if (key.equals("snowy_plains") || key.equals("snowy_taiga") || key.equals("ice_spikes")
                        || key.equals("frozen_peaks") || key.equals("snowy_slopes") || tempMean < -9.0) {
                    BlockState top = (key.equals("snowy_taiga") || key.equals("taiga")) ? Blocks.SNOW.getDefaultState() : Blocks.SNOW_BLOCK.getDefaultState();
                    if (key.equals("ice_spikes")) {
                        chunk.setBlockState(pos.set(wx, surfaceY, wz), Blocks.PACKED_ICE.getDefaultState(), false);
                    } else {
                        chunk.setBlockState(pos.set(wx, surfaceY, wz), Blocks.GRASS_BLOCK.getDefaultState(), false);
                        chunk.setBlockState(pos.set(wx, surfaceY + 1, wz), Blocks.SNOW.getDefaultState(), false);
                    }
                    for (int d = 1; d <= 3; d++) chunk.setBlockState(pos.set(wx, surfaceY - d, wz), Blocks.DIRT.getDefaultState(), false);
                    continue;
                }

                // 苔原（grove）：按设定用苔藓块 + 灰化土/粗泥土薄层替换表现，不新增群系
                if (key.equals("grove") || (tempMean < -1.5 && tempMean > -10.0 && key.equals("snowy_plains"))) {
                    boolean mossPatch = Math.abs((wx * 73856093 ^ wz * 19349663) % 7) < 4;
                    BlockState top = mossPatch ? Blocks.MOSS_BLOCK.getDefaultState()
                            : (((wx + wz) & 1) == 0 ? Blocks.PODZOL.getDefaultState() : Blocks.COARSE_DIRT.getDefaultState());
                    chunk.setBlockState(pos.set(wx, surfaceY, wz), top, false);
                    for (int d = 1; d <= 3; d++) {
                        BlockState sub = (d % 2 == 0) ? Blocks.COARSE_DIRT.getDefaultState() : Blocks.DIRT.getDefaultState();
                        chunk.setBlockState(pos.set(wx, surfaceY - d, wz), sub, false);
                    }
                    continue;
                }

                // 裸岩山脊：非常陡的高坡不铺厚草皮，保持石头感（简单按周围高差判断）
                int hx = chunk.sampleHeightmap(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, Math.min(15, dx + 1), dz);
                int hz = chunk.sampleHeightmap(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, dx, Math.min(15, dz + 1));
                boolean steepRock = Math.max(Math.abs(hx - surfaceY), Math.abs(hz - surfaceY)) > 5 && surfaceY > 150;
                if (steepRock || NO_GRASS_BIOMES.contains(key) || key.equals("stony_peaks")) {
                    chunk.setBlockState(pos.set(wx, surfaceY, wz), Blocks.STONE.getDefaultState(), false);
                    continue;
                }

                // 标准温带/热带草皮 + 3 格泥土层
                chunk.setBlockState(pos.set(wx, surfaceY, wz), Blocks.GRASS_BLOCK.getDefaultState(), false);
                for (int d = 1; d <= 3; d++) {
                    BlockState sub = (d == 3 && key.equals("jungle")) ? Blocks.ROOTED_DIRT.getDefaultState() : Blocks.DIRT.getDefaultState();
                    chunk.setBlockState(pos.set(wx, surfaceY - d, wz), sub, false);
                }
            }
        }
    }
}
