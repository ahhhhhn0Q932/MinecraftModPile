package dev.geow.worldgen.chunk;

import dev.geow.geo.GeoHashes;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.LeavesBlock;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.Heightmap;
import net.minecraft.world.StructureWorldAccess;
import net.minecraft.world.chunk.Chunk;

/**
 * 气候带林相生成器（0.3.4 调优版）：
 * - 形态保留气候差异（雨林板根伞冠 / 温带阔叶圆冠 / 泰加尖塔窄冠 / 岳桦风弯多干 / 矮曲林贴地），
 *   但「密度」回归 MC 原版自然水平（树叶是实心方块，过密会导致林下黑成刷怪笼）；
 * - 树冠顶部强制盖顶（原木上方必有树叶帽），彻底消灭「顶部光秃木桩露出来」；
 * - 主干高大：普通阔叶高 11~16 格、雨林高树 18~26 格、泰加高杉 16~24 格（均远超 1.8 格玩家身高）。
 */
public final class ForestTreeDecorator {
    private ForestTreeDecorator() {}

    public static void generateForestTrees(StructureWorldAccess world, Chunk chunk, long worldSeed) {
        int startX = chunk.getPos().getStartX(), startZ = chunk.getPos().getStartZ();
        long chunkSeed = GeoHashes.hashCoords(chunk.getPos().x, chunk.getPos().z, worldSeed, 0xF03E57L);
        SplitMixRng rng = new SplitMixRng(chunkSeed);

        int cx = startX + 8, cz = startZ + 8;
        int hmY = world.getTopY(Heightmap.Type.WORLD_SURFACE_WG, cx, cz);
        String key = chunk.getBiomeForNoiseGen(cx, Math.max(64, hmY), cz).getKey().map(k -> k.getValue().getPath()).orElse("plains");
        double relAlt = Math.max(0.0, hmY - 64);

        // 注意：我们要种在干净草地上（原版 Features 已铺过草皮泥土），且不要依赖群系判定——
        // 先确认群系，若群系因某些原因仍为森林系则种 hmY={} relAlt={}", key, hmY, relAlt); }
        switch (key) {
            case "jungle": genTropicalRainforest(world, startX, startZ, rng); break;
            case "sparse_jungle": genMonsoonForest(world, startX, startZ, rng); break;
            case "bamboo_jungle": genBambooForest(world, startX, startZ, rng); break;
            case "forest": case "flower_forest": genTemperateBroadleaf(world, startX, startZ, 13, rng); break;
            case "dark_forest": genTemperateBroadleaf(world, startX, startZ, 20, rng); break;
            case "birch_forest": genBirchForest(world, startX, startZ, 14, rng); break;
            case "old_growth_birch_forest": genBirchForest(world, startX, startZ, 20, rng); break;
            case "taiga": case "snowy_taiga": genBorealTaiga(world, startX, startZ, 18, rng); break;
            case "old_growth_pine_taiga": case "old_growth_spruce_taiga": genBorealTaiga(world, startX, startZ, 22, rng); break;
            case "meadow":
                if (relAlt < 165) genSubalpineErmanBirch(world, startX, startZ, rng);
                else if (relAlt < 195) genAlpineKrummholz(world, startX, startZ, rng);
                break;
            case "windswept_forest":
                if (relAlt < 170) genSubalpineErmanBirch(world, startX, startZ, rng);
                break;
            case "plains": case "sunflower_plains":
                if (rng.nextInt(4) == 0) {
                    int x = startX + rng.nextInt(16), z = startZ + rng.nextInt(16);
                    int y = findPlantGround(world, x, z);
                    if (y > 0) placeRoundBroadTree(world, x, y, z, 10 + rng.nextInt(3), false, rng);
                }
                break;
            default: break;
        }
    }

    private static int findPlantGround(StructureWorldAccess world, int x, int z) {
        // 从高处往下找第一个非空气且非树叶、非原木的自然地面方块（不依赖已被重置的 heightmap 单值）
        int topY = world.getTopY(Heightmap.Type.WORLD_SURFACE, x, z);
        if (topY < 60 || topY > world.getTopY() - 12) topY = 120;
        int foundY = -1;
        for (int y = Math.min(topY, world.getTopY() - 10); y >= 62; y--) {
            BlockPos p = new BlockPos(x, y, z);
            BlockState s = world.getBlockState(p);
            if (s.isAir() || s.getBlock() instanceof LeavesBlock || s.isIn(BlockTags.LOGS) || s.isOf(Blocks.SNOW)) continue;
            if (s.isIn(BlockTags.DIRT) || s.isOf(Blocks.GRASS_BLOCK) || s.isOf(Blocks.PODZOL) || s.isOf(Blocks.MOSS_BLOCK)) {
                foundY = y + 1;
            }
            break; // 遇到第一个固体地面就停，确保不长在半空
        }
        if (foundY <= 0) return -1;
        // 清掉落点上方一格的积雪/草/花
        BlockPos head = new BlockPos(x, foundY, z);
        BlockState above = world.getBlockState(head);
        if (above.isOf(Blocks.SNOW) || above.isIn(BlockTags.FLOWERS) || above.isOf(Blocks.GRASS) || above.isOf(Blocks.TALL_GRASS)) {
            world.setBlockState(head, Blocks.AIR.getDefaultState(), 2);
        }
        return foundY;
    }

    private static boolean hasTrunkNear(StructureWorldAccess world, int x, int y, int z, int radius) {
        BlockPos.Mutable p = new BlockPos.Mutable();
        for (int dx = -radius; dx <= radius; dx += 2) {
            for (int dz = -radius; dz <= radius; dz += 2) {
                for (int dy = -1; dy <= 4; dy++) {
                    if (world.getBlockState(p.set(x + dx, y + dy, z + dz)).isIn(BlockTags.LOGS)) return true;
                }
            }
        }
        return false;
    }

    private static void putLeafIfFree(StructureWorldAccess world, int x, int y, int z, BlockState leaf) {
        int bot = world.getBottomY(), top = world.getTopY() - 1;
        if (y < bot || y >= top) return;
        BlockPos p = new BlockPos(x, y, z);
        BlockState cur = world.getBlockState(p);
        // 关键：允许覆盖同株树干顶端一小格以防露桩，但不覆盖其他完整树干中段
        if (cur.isAir() || cur.getBlock() instanceof LeavesBlock || cur.isOf(Blocks.SNOW)) {
            world.setBlockState(p, leaf, 2);
        }
    }

    private static void putTrunk(StructureWorldAccess world, int x, int y, int z, BlockState log) {
        int bot = world.getBottomY(), top = world.getTopY() - 1;
        if (y < bot || y >= top) return;
        BlockPos p = new BlockPos(x, y, z);
        BlockState cur = world.getBlockState(p);
        if (cur.isAir() || cur.getBlock() instanceof LeavesBlock || cur.isOf(Blocks.SNOW)) {
            world.setBlockState(p, log, 2);
        }
    }

    // 1. 热带雨林：高大板根+大伞冠，密度降到自然层（20棵高树/区块，不再遮天刷怪）
    private static void genTropicalRainforest(StructureWorldAccess world, int sx, int sz, SplitMixRng rng) {
        BlockState log = Blocks.JUNGLE_LOG.getDefaultState(), leaf = Blocks.JUNGLE_LEAVES.getDefaultState();
        for (int i = 0; i < 22; i++) {
            int x = sx + rng.nextInt(16), z = sz + rng.nextInt(16);
            int y = findPlantGround(world, x, z);
            if (y < 0 || hasTrunkNear(world, x, y, z, 4)) continue;
            int h = 18 + rng.nextInt(9);
            for (int dy = 0; dy < h; dy++) putTrunk(world, x, y + dy, z, log);
            for (int d = 0; d < 5; d++) {
                putTrunk(world, x + 1, y + d, z, log); putTrunk(world, x - 1, y + d, z, log);
                putTrunk(world, x, y + d, z + 1, log); putTrunk(world, x, y + d, z - 1, log);
            }
            placeUmbrellaCanopy(world, x, y + h, z, 5, leaf, log);
        }
    }

    private static void genMonsoonForest(StructureWorldAccess world, int sx, int sz, SplitMixRng rng) {
        for (int i = 0; i < 12; i++) {
            int x = sx + rng.nextInt(16), z = sz + rng.nextInt(16);
            int y = findPlantGround(world, x, z);
            if (y < 0 || hasTrunkNear(world, x, y, z, 4)) continue;
            placeRoundBroadTree(world, x, y, z, 12 + rng.nextInt(4), false, rng);
        }
    }

    private static void genBambooForest(StructureWorldAccess world, int sx, int sz, SplitMixRng rng) {
        for (int c = 0; c < 10; c++) {
            int cx = sx + rng.nextInt(16), cz = sz + rng.nextInt(16);
            for (int b = 0; b < 5; b++) {
                int x = cx + rng.nextInt(5) - 2, z = cz + rng.nextInt(5) - 2;
                int y = findPlantGround(world, x, z);
                if (y < 0) continue;
                int bh = 10 + rng.nextInt(9);
                for (int dy = 0; dy < bh; dy++) {
                    BlockPos p = new BlockPos(x, y + dy, z);
                    if (world.getBlockState(p).isAir() || world.getBlockState(p).isOf(Blocks.BAMBOO)) world.setBlockState(p, Blocks.BAMBOO.getDefaultState(), 2);
                    else break;
                }
            }
        }
        for (int i = 0; i < 8; i++) {
            int x = sx + rng.nextInt(18), z = sz + rng.nextInt(18);
            int y = findPlantGround(world, x, z);
            if (y < 0 || hasTrunkNear(world, x, y, z, 4)) continue;
            placeRoundBroadTree(world, x, y, z, 11 + rng.nextInt(4), false, rng);
        }
    }

    // 4. 温带落叶阔叶林：12~13 棵/区块（疏朗阳光，不刷怪），主干 11~16 格高
    private static void genTemperateBroadleaf(StructureWorldAccess world, int sx, int sz, int count, SplitMixRng rng) {
        for (int i = 0; i < count; i++) {
            int x = sx + rng.nextInt(16), z = sz + rng.nextInt(16);
            int y = findPlantGround(world, x, z);
            if (y < 0 || hasTrunkNear(world, x, y, z, 4)) continue;
            if (rng.nextInt(100) < 25) {
                placeBirchLikeTree(world, x, y, z, 10 + rng.nextInt(4), rng);
            } else {
                placeRoundBroadTree(world, x, y, z, 11 + rng.nextInt(6), rng.nextInt(10) == 0, rng);
            }
        }
    }

    private static void placeRoundBroadTree(StructureWorldAccess world, int x, int y, int z, int trunkH, boolean darkStyle, SplitMixRng rng) {
        BlockState log = darkStyle ? Blocks.DARK_OAK_LOG.getDefaultState() : Blocks.OAK_LOG.getDefaultState();
        BlockState leaf = darkStyle ? Blocks.DARK_OAK_LEAVES.getDefaultState() : Blocks.OAK_LEAVES.getDefaultState();
        // 主干高 trunkH（只长到 y+trunkH-1，顶端由树冠盖顶！）
        for (int dy = 0; dy < trunkH; dy++) putTrunk(world, x, y + dy, z, log);

        int startY = y + trunkH - 5;
        int[] radii = {3, 4, 4, 3, 2, 1}; // 6 层，最后一层 y+trunkH+1 半径1盖顶
        for (int li = 0; li < radii.length; li++) {
            int rad = radii[li], wy = startY + li;
            for (int dx = -rad; dx <= rad; dx++) {
                for (int dz = -rad; dz <= rad; dz++) {
                    if (dx * dx + dz * dz > rad * rad + 1) continue;
                    // 在树干顶端 y+trunkH-1 处若 dx=dz=0 可覆盖或让下一层盖顶，wy>=y+trunkH 时全部放叶子覆盖顶端
                    putLeafIfFreeOrCapTop(world, x + dx, wy, z + dz, leaf, wy >= y + trunkH - 1);
                }
            }
        }
    }

    private static void putLeafIfFreeOrCapTop(StructureWorldAccess world, int x, int y, int z, BlockState leaf, boolean allowCapTrunkTip) {
        int bot = world.getBottomY(), top = world.getTopY() - 1;
        if (y < bot || y >= top) return;
        BlockPos p = new BlockPos(x, y, z);
        BlockState cur = world.getBlockState(p);
        if (cur.isAir() || cur.getBlock() instanceof LeavesBlock || cur.isOf(Blocks.SNOW) || allowCapTrunkTip && cur.isIn(BlockTags.LOGS)) {
            world.setBlockState(p, leaf, 2);
        }
    }

    private static void placeUmbrellaCanopy(StructureWorldAccess world, int x, int topY, int z, int rad, BlockState leaf, BlockState log) {
        for (int dy = -5; dy <= 3; dy++) {
            for (int dx = -rad; dx <= rad; dx++) {
                for (int dz = -rad; dz <= rad; dz++) {
                    double d2 = dx * dx + dz * dz;
                    double lim = (dy <= 0 ? rad : (rad - dy * 0.85)) * (dy <= 0 ? rad : (rad - dy * 0.85));
                    if (d2 > lim) continue;
                    // 顶层 dy>=0 时允许覆盖树干尖顶防露桩
                    putLeafIfFreeOrCapTop(world, x + dx, topY + dy, z + dz, leaf, dy >= -1);
                }
            }
        }
    }

    private static void genBirchForest(StructureWorldAccess world, int sx, int sz, int count, SplitMixRng rng) {
        for (int i = 0; i < count; i++) {
            int x = sx + rng.nextInt(16), z = sz + rng.nextInt(16);
            int y = findPlantGround(world, x, z);
            if (y < 0 || hasTrunkNear(world, x, y, z, 4)) continue;
            placeBirchLikeTree(world, x, y, z, 11 + rng.nextInt(5), rng);
        }
    }

    private static void placeBirchLikeTree(StructureWorldAccess world, int x, int y, int z, int h, SplitMixRng rng) {
        BlockState log = Blocks.BIRCH_LOG.getDefaultState(), leaf = Blocks.BIRCH_LEAVES.getDefaultState();
        for (int dy = 0; dy < h; dy++) putTrunk(world, x, y + dy, z, log);
        int startY = y + h - 4;
        int[] radii = {3, 3, 2, 1, 1}; // 5 层盖顶
        for (int li = 0; li < radii.length; li++) {
            int rad = radii[li], wy = startY + li;
            for (int dx = -rad; dx <= rad; dx++) {
                for (int dz = -rad; dz <= rad; dz++) {
                    if (Math.abs(dx) == rad && Math.abs(dz) == rad && rad > 1) continue;
                    putLeafIfFreeOrCapTop(world, x + dx, wy, z + dz, leaf, wy >= y + h - 1);
                }
            }
        }
    }

    // 5. 亚寒带泰加林：16~23 格高尖塔云杉，密度 18~22 棵/区块（林下透光）
    private static void genBorealTaiga(StructureWorldAccess world, int sx, int sz, int count, SplitMixRng rng) {
        for (int i = 0; i < count; i++) {
            int x = sx + rng.nextInt(16), z = sz + rng.nextInt(16);
            if (x < sx - 3 || x >= sx + 19 || z < sz - 3 || z >= sz + 19) continue;
            int y = findPlantGround(world, x, z);
            if (y < 0 || hasTrunkNear(world, x, y, z, 3)) continue;
            placeTallSpruce(world, x, y, z, 16 + rng.nextInt(8));
        }
    }

    private static void placeTallSpruce(StructureWorldAccess world, int x, int y, int z, int h) {
        BlockState log = Blocks.SPRUCE_LOG.getDefaultState(), leaf = Blocks.SPRUCE_LEAVES.getDefaultState();
        for (int dy = 0; dy < h; dy++) putTrunk(world, x, y + dy, z, log);
        int wy = y + 4, step = 0;
        while (wy <= y + h + 2) {
            int r = (step % 3 == 0) ? 3 : ((step % 3 == 1) ? 2 : 1);
            if (wy >= y + h) r = (wy == y + h) ? 1 : 1;
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.abs(dx) == r && Math.abs(dz) == r && r > 1) continue;
                    if (dx == 0 && dz == 0 && wy < y + h) continue;
                    putLeafIfFreeOrCapTop(world, x + dx, wy, z + dz, leaf, wy >= y + h - 1);
                }
            }
            step++; wy++;
        }
        // 顶针盖叶确保原木尖顶不外露
        putLeafIfFreeOrCapTop(world, x, y + h, z, leaf, true);
        putLeafIfFree(world, x, y + h + 1, z, leaf);
    }

    // 6. 高山岳桦：稀疏疏林（8~12棵/区块），顺风弯曲多干
    private static void genSubalpineErmanBirch(StructureWorldAccess world, int sx, int sz, SplitMixRng rng) {
        for (int i = 0; i < 12; i++) {
            int x = sx + rng.nextInt(16), z = sz + rng.nextInt(16);
            int y = findPlantGround(world, x, z);
            if (y < 0 || hasTrunkNear(world, x, y, z, 4)) continue;
            placeWindBentBirch(world, x, y, z, 7 + rng.nextInt(4), 2 + rng.nextInt(2), rng);
        }
    }

    private static void placeWindBentBirch(StructureWorldAccess world, int x, int y, int z, int h, int bendDX, SplitMixRng rng) {
        BlockState log = Blocks.BIRCH_LOG.getDefaultState(), leaf = Blocks.BIRCH_LEAVES.getDefaultState();
        int topX = x;
        for (int dy = 0; dy < h; dy++) {
            int offsetX = (dy >= h / 2) ? (int) Math.round(((double) (dy - h / 2) / Math.max(1, h - h / 2)) * bendDX) : 0;
            int tx = x + offsetX;
            if (dy > h / 2 && offsetX > 0) putTrunk(world, tx - 1, y + dy - 1, z, log);
            putTrunk(world, tx, y + dy, z, log);
            topX = tx;
        }
        for (int dx = -2; dx <= 3; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                for (int dy = -2; dy <= 2; dy++) {
                    if (dx * dx + dz * dz + dy * dy * 2 > 9) continue;
                    putLeafIfFreeOrCapTop(world, topX + dx, y + h + dy, z + dz, leaf, true);
                }
            }
        }
    }

    // 7. 高山矮曲林：少量贴地灌丛与杜鹃花丛
    private static void genAlpineKrummholz(StructureWorldAccess world, int sx, int sz, SplitMixRng rng) {
        for (int i = 0; i < 8; i++) {
            int x = sx + rng.nextInt(16), z = sz + rng.nextInt(16);
            int y = findPlantGround(world, x, z);
            if (y < 0) continue;
            int tx = x;
            for (int dy = 0; dy < 3; dy++) {
                tx += (rng.nextBoolean() ? 1 : 0);
                putTrunk(world, tx, y + dy, z, Blocks.BIRCH_LOG.getDefaultState());
            }
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    if (Math.abs(dx) == 2 && Math.abs(dz) == 2) continue;
                    putLeafIfFree(world, tx + dx, y + 2, z + dz, Blocks.BIRCH_LEAVES.getDefaultState());
                    if (Math.abs(dx) <= 1 && Math.abs(dz) <= 1) putLeafIfFreeOrCapTop(world, tx + dx, y + 3, z + dz, Blocks.BIRCH_LEAVES.getDefaultState(), true);
                }
            }
        }
        for (int i = 0; i < 16; i++) {
            int x = sx + rng.nextInt(16), z = sz + rng.nextInt(16);
            int y = findPlantGround(world, x, z);
            if (y < 0) continue;
            BlockPos p = new BlockPos(x, y, z);
            if (world.getBlockState(p).isAir()) world.setBlockState(p, (i % 3 == 0) ? Blocks.FLOWERING_AZALEA.getDefaultState() : Blocks.AZALEA.getDefaultState(), 2);
        }
    }

    /** 确定性轻量随机数发生器（SplitMix64），不使用 java.util.Random 实例，符合项目「禁 new Random()」铁律。 */
    private static final class SplitMixRng {
        private long state;
        SplitMixRng(long seed) { this.state = seed; }
        long nextLong() {
            long z = (state += 0x9E3779B97F4A7C15L);
            z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
            z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
            return z ^ (z >>> 31);
        }
        int nextInt(int bound) {
            if (bound <= 1) return 0;
            return (int) ((nextLong() >>> 1) % bound);
        }
        boolean nextBoolean() { return (nextLong() & 1L) != 0; }
    }
}
