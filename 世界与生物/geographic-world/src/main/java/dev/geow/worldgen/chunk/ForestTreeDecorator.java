package dev.geow.worldgen.chunk;

import dev.geow.geo.GeoHashes;
import dev.geow.geo.LatitudeMath;
import java.util.Random;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.LeavesBlock;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.Heightmap;
import net.minecraft.world.StructureWorldAccess;
import net.minecraft.world.chunk.Chunk;

/**
 * 按气候带与垂直带谱生成差异化林相（全部原版方块，零新材质）：
 * 1. 热带雨林：高大笔直板根干 + 宽大伞冠 + 下层小乔木复层林，郁闭度极高（70~85棵/区块，高 16~24）；
 * 2. 热带季雨林：中型高伞冠（30~38棵/区块，高 11~16）；
 * 3. 亚热带竹林与常绿阔叶混交：密集竹竿簇（高 10~18）混生常绿阔叶（60~75簇/区块）；
 * 4. 温带落叶阔叶林：饱满圆球形宽冠橡树/桦木（45~60棵/区块，干高 9~14，郁闭度高）；
 * 5. 亚寒带泰加林：尖塔形窄冠云杉（55~75棵/区块，干高 14~23，冠窄透光，与阔叶林形态截然不同）；
 * 6. 高山岳桦林（林线过渡带）：受强风压歪的风塑弯曲树干桦木，多丛生、冠小而稀（24~34棵/区块，干高 6~9 并顺风倾斜）；
 * 7. 高山矮曲林（最贴近林线的过渡带）：贴地扭曲矮小团块树冠与杜鹃灌丛混生（12~18棵/区块，高仅 3~5 格）；
 * 森林上限以上自动不再长树，自然过渡为高山草甸。
 */
public final class ForestTreeDecorator {
    private ForestTreeDecorator() {}

    public static void generateForestTrees(StructureWorldAccess world, Chunk chunk, long worldSeed) {
        int startX = chunk.getPos().getStartX(), startZ = chunk.getPos().getStartZ();
        long chunkSeed = GeoHashes.hashCoords(chunk.getPos().x, chunk.getPos().z, worldSeed, 0xF03E57L);
        Random rng = new Random(chunkSeed);

        // 判定该区块的林相类型（按中心列群系 + 海拔带谱细分）
        int cx = startX + 8, cz = startZ + 8;
        int hmY = world.getTopY(Heightmap.Type.WORLD_SURFACE_WG, cx, cz);
        String key = chunk.getBiomeForNoiseGen(cx, Math.max(64, hmY), cz).getKey().map(k -> k.getValue().getPath()).orElse("plains");

        double relAlt = Math.max(0.0, hmY - 64);
        String profile = null;

        switch (key) {
            case "jungle": profile = "tropical_rainforest"; break;
            case "sparse_jungle": profile = "monsoon_forest"; break;
            case "bamboo_jungle": profile = "bamboo_subtropical"; break;
            case "forest": case "flower_forest": profile = "temperate_broadleaf"; break;
            case "dark_forest": profile = "dark_dense_broadleaf"; break;
            case "old_growth_birch_forest": case "birch_forest": profile = "birch_forest"; break;
            case "taiga": case "snowy_taiga": case "old_growth_pine_taiga": case "old_growth_spruce_taiga":
                profile = "boreal_taiga"; break;
            case "meadow":
                // 垂直带谱：草甸海拔较低段出现岳桦疏林，接近森林上限为矮曲林，更高海拔草甸不长树！
                if (relAlt < 165) profile = "subalpine_birch_ermans";       // 岳桦林
                else if (relAlt < 200) profile = "alpine_krummholz";         // 高山矮曲林
                break;
            case "grove":
                // 苔原边缘温暖南坡的疏朗矮林/灌丛
                if (relAlt < 130) profile = "tundra_edge_shrub";
                break;
            case "windswept_forest":
                if (relAlt < 170) profile = "subalpine_birch_ermans";
                else if (relAlt < 200) profile = "alpine_krummholz";
                break;
            case "plains": case "sunflower_plains": profile = "plains_scattered"; break;
            default: return;
        }
        if (profile == null) return;

        switch (profile) {
            case "tropical_rainforest" -> genTropicalRainforest(world, startX, startZ, rng);
            case "monsoon_forest" -> genMonsoonForest(world, startX, startZ, rng);
            case "bamboo_subtropical" -> genBambooForest(world, startX, startZ, rng);
            case "temperate_broadleaf" -> genTemperateBroadleaf(world, startX, startZ, 52, false, rng);
            case "dark_dense_broadleaf" -> genTemperateBroadleaf(world, startX, startZ, 66, true, rng);
            case "birch_forest" -> genBirchForest(world, startX, startZ, rng);
            case "boreal_taiga" -> genBorealTaiga(world, startX, startZ, rng);
            case "subalpine_birch_ermans" -> genSubalpineErmanBirch(world, startX, startZ, rng);
            case "alpine_krummholz" -> genAlpineKrummholz(world, startX, startZ, rng);
            case "tundra_edge_shrub" -> genTundraShrub(world, startX, startZ, rng);
            case "plains_scattered" -> {
                for (int i = 0; i < 2; i++) {
                    int x = startX + rng.nextInt(16), z = startZ + rng.nextInt(16);
                    int y = findPlantGround(world, x, z, false);
                    if (y > 0) placeRoundBroadTree(world, x, y, z, 7 + rng.nextInt(3), false, rng);
                }
            }
            default -> {}
        }
    }

    private static int findPlantGround(StructureWorldAccess world, int x, int z, boolean allowSlope) {
        int y = world.getTopY(Heightmap.Type.WORLD_SURFACE_WG, x, z);
        if (y <= world.getBottomY() + 4 || y >= world.getTopY() - 26) return -1;
        BlockPos head = new BlockPos(x, y, z);
        BlockState top = world.getBlockState(head);
        // 清理覆盖的积雪方块
        if (top.isOf(Blocks.SNOW) || top.isOf(Blocks.SNOW_BLOCK) && world.getBlockState(head.down()).isIn(BlockTags.DIRT)) {
            world.setBlockState(head, Blocks.AIR.getDefaultState(), 2);
        }
        BlockPos soil = new BlockPos(x, y - 1, z);
        BlockState s = world.getBlockState(soil);
        boolean ok = s.isIn(BlockTags.DIRT) || s.isOf(Blocks.GRASS_BLOCK) || s.isOf(Blocks.PODZOL)
                || s.isOf(Blocks.COARSE_DIRT) || s.isOf(Blocks.MOSS_BLOCK) || s.isOf(Blocks.MYCELIUM);
        if (!ok) return -1;
        if (!allowSlope) {
            // 检查是否过于陡崖
            int hN = world.getTopY(Heightmap.Type.WORLD_SURFACE_WG, x + 2, z);
            if (Math.abs(hN - y) > 4) return -1;
        }
        return y;
    }

    private static boolean hasTrunkNear(StructureWorldAccess world, int x, int y, int z, int radius) {
        BlockPos.Mutable p = new BlockPos.Mutable();
        for (int dx = -radius; dx <= radius; dx += 2) {
            for (int dz = -radius; dz <= radius; dz += 2) {
                for (int dy = 0; dy <= 3; dy++) {
                    if (world.getBlockState(p.set(x + dx, y + dy, z + dz)).isIn(BlockTags.LOGS)) return true;
                }
            }
        }
        return false;
    }

    private static void putLeafIfFree(StructureWorldAccess world, int x, int y, int z, BlockState leaf, boolean overwriteSnow) {
        int bot = world.getBottomY(), top = world.getTopY() - 1;
        if (y < bot || y >= top) return;
        BlockPos p = new BlockPos(x, y, z);
        BlockState cur = world.getBlockState(p);
        if (cur.isAir() || cur.getBlock() instanceof LeavesBlock || (overwriteSnow && (cur.isOf(Blocks.SNOW) || cur.isOf(Blocks.SNOW_BLOCK)))) {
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

    // ============ 1. 热带雨林：双层复层林，上层 16~24 格大伞冠、下层 6~10 格小乔木，板根加粗 ============
    private static void genTropicalRainforest(StructureWorldAccess world, int sx, int sz, Random rng) {
        BlockState log = Blocks.JUNGLE_LOG.getDefaultState();
        BlockState leaf = Blocks.JUNGLE_LEAVES.getDefaultState();
        // 上层大树：72 次尝试，最小间距 4
        for (int i = 0; i < 74; i++) {
            int x = sx + rng.nextInt(24) - 4, z = sz + rng.nextInt(24) - 4;
            if (hasTrunkNear(world, x, world.getTopY(Heightmap.Type.WORLD_SURFACE_WG, x, z), z, 4)) continue;
            int y = findPlantGround(world, x, z, true);
            if (y < 0) continue;
            int h = 16 + rng.nextInt(9); // 16~24 格高耸主干
            // 主干笔直向上（距顶端 4 格以下不分叉），底部做 2×2 板根加粗效果（四面各延伸 1 格支柱）
            for (int dy = 0; dy < h; dy++) putTrunk(world, x, y + dy, z, log);
            // 底部板根支柱
            for (int d = 0; d < 5; d++) {
                putTrunk(world, x + 1, y + d, z, log);
                putTrunk(world, x - 1, y + d, z, log);
                putTrunk(world, x, y + d, z + 1, log);
                putTrunk(world, x, y + d, z - 1, log);
            }
            // 宽大半球伞冠（顶高 h+3，半径最大 5~6 格）
            int top = y + h;
            int rad = 5 + (rng.nextInt(2));
            for (int dy = -4; dy <= 3; dy++) {
                for (int dx = -rad; dx <= rad; dx++) {
                    for (int dz = -rad; dz <= rad; dz++) {
                        double d2 = dx * dx + dz * dz;
                        double layerR = dy <= 0 ? (rad * rad) : ((rad - dy * 0.85) * (rad - dy * 0.85));
                        if (d2 > layerR) continue;
                        if (d2 > (rad - 1.2) * (rad - 1.2) && rng.nextInt(5) == 0) continue;
                        if (dx == 0 && dz == 0 && dy < 0) continue;
                        putLeafIfFree(world, x + dx, top + dy, z + dz, leaf, true);
                    }
                }
            }
        }
        // 下层小乔木与棕榈状树（8~11 格，填补中层郁闭空隙）
        for (int i = 0; i < 40; i++) {
            int x = sx + rng.nextInt(20) - 2, z = sz + rng.nextInt(20) - 2;
            int y = findPlantGround(world, x, z, true);
            if (y < 0) continue;
            placeRoundBroadTree(world, x, y, z, 7 + rng.nextInt(5), false, rng);
        }
    }

    // ============ 2. 热带季雨林：中型高伞冠乔木 ============
    private static void genMonsoonForest(StructureWorldAccess world, int sx, int sz, Random rng) {
        for (int i = 0; i < 38; i++) {
            int x = sx + rng.nextInt(20) - 2, z = sz + rng.nextInt(20) - 2;
            int y = findPlantGround(world, x, z, true);
            if (y < 0 || hasTrunkNear(world, x, y, z, 3)) continue;
            placeRoundBroadTree(world, x, y, z, 11 + rng.nextInt(5), false, rng);
        }
    }

    // ============ 3. 亚热带竹林与常绿阔叶混交 ============
    private static void genBambooForest(StructureWorldAccess world, int sx, int sz, Random rng) {
        BlockState bamboo = Blocks.BAMBOO.getDefaultState();
        BlockState leaves = Blocks.BAMBOO.getDefaultState();
        // 竹竿丛生斑块
        for (int clump = 0; clump < 18; clump++) {
            int cx = sx + rng.nextInt(16), cz = sz + rng.nextInt(16);
            for (int b = 0; b < 7; b++) {
                int x = cx + rng.nextInt(5) - 2, z = cz + rng.nextInt(5) - 2;
                int y = findPlantGround(world, x, z, true);
                if (y < 0) continue;
                int bh = 10 + rng.nextInt(9); // 竹高 10~18 格
                for (int dy = 0; dy < bh; dy++) {
                    BlockPos p = new BlockPos(x, y + dy, z);
                    BlockState cur = world.getBlockState(p);
                    if (cur.isAir() || cur.isOf(Blocks.BAMBOO)) {
                        world.setBlockState(p, bamboo, 2);
                    } else break;
                }
            }
        }
        // 混生常绿阔叶（棕榈/樟树形态）
        for (int i = 0; i < 24; i++) {
            int x = sx + rng.nextInt(18), z = sz + rng.nextInt(18);
            int y = findPlantGround(world, x, z, true);
            if (y < 0 || hasTrunkNear(world, x, y, z, 3)) continue;
            placeRoundBroadTree(world, x, y, z, 10 + rng.nextInt(4), false, rng);
        }
    }

    // ============ 4. 温带落叶阔叶林：圆球/卵圆饱满树冠（橡木与桦木自然混交） ============
    private static void genTemperateBroadleaf(StructureWorldAccess world, int sx, int sz, int count, boolean darkOakLike, Random rng) {
        for (int i = 0; i < count; i++) {
            int x = sx + rng.nextInt(24) - 4, z = sz + rng.nextInt(24) - 4;
            if (x < sx - 3 || x >= sx + 19 || z < sz - 3 || z >= sz + 19) continue;
            int y = findPlantGround(world, x, z, false);
            if (y < 0 || hasTrunkNear(world, x, y, z, 3)) continue;
            if (rng.nextInt(100) < (darkOakLike ? 88 : 26)) {
                placeBirchLikeTree(world, x, y, z, 8 + rng.nextInt(4), rng);
            } else {
                int h = darkOakLike ? (11 + rng.nextInt(5)) : (9 + rng.nextInt(6));
                placeRoundBroadTree(world, x, y, z, h, darkOakLike, rng);
            }
        }
    }

    private static void placeRoundBroadTree(StructureWorldAccess world, int x, int y, int z, int trunkH, boolean darkStyle, Random rng) {
        BlockState log = darkStyle ? Blocks.DARK_OAK_LOG.getDefaultState() : Blocks.OAK_LOG.getDefaultState();
        BlockState leaf = darkStyle ? Blocks.DARK_OAK_LEAVES.getDefaultState() : Blocks.OAK_LEAVES.getDefaultState();
        int crownLayers = darkStyle ? 5 : 6;
        int startY = y + trunkH - crownLayers + 1;
        // 主干
        for (int dy = 0; dy < trunkH; dy++) putTrunk(world, x, y + dy, z, log);
        // 卵圆饱满冠：下层半径 2~3、中层 3、上层收束到 1
        int[] radii = darkStyle ? new int[]{3, 3, 3, 2, 1} : new int[]{2, 3, 3, 3, 2, 1};
        for (int li = 0; li < crownLayers && li < radii.length; li++) {
            int rad = radii[li];
            int wy = startY + li;
            for (int dx = -rad; dx <= rad; dx++) {
                for (int dz = -rad; dz <= rad; dz++) {
                    if (dx * dx + dz * dz > rad * rad + rad) continue;
                    if (dx == 0 && dz == 0 && wy < y + trunkH) continue;
                    putLeafIfFree(world, x + dx, wy, z + dz, leaf, true);
                }
            }
        }
    }

    // ============ 白桦林与桦木形 ============
    private static void genBirchForest(StructureWorldAccess world, int sx, int sz, Random rng) {
        for (int i = 0; i < 52; i++) {
            int x = sx + rng.nextInt(24) - 4, z = sz + rng.nextInt(24) - 4;
            if (x < sx - 3 || x >= sx + 19 || z < sz - 3 || z >= sz + 19) continue;
            int y = findPlantGround(world, x, z, false);
            if (y < 0 || hasTrunkNear(world, x, y, z, 3)) continue;
            placeBirchLikeTree(world, x, y, z, 9 + rng.nextInt(5), rng);
        }
    }

    private static void placeBirchLikeTree(StructureWorldAccess world, int x, int y, int z, int h, Random rng) {
        BlockState log = Blocks.BIRCH_LOG.getDefaultState();
        BlockState leaf = Blocks.BIRCH_LEAVES.getDefaultState();
        for (int dy = 0; dy < h; dy++) putTrunk(world, x, y + dy, z, log);
        int startY = y + h - 4;
        int[] radii = {2, 3, 2, 1};
        for (int li = 0; li < 4; li++) {
            int rad = radii[li], wy = startY + li;
            for (int dx = -rad; dx <= rad; dx++) {
                for (int dz = -rad; dz <= rad; dz++) {
                    if (Math.abs(dx) == rad && Math.abs(dz) == rad && rad > 1) continue;
                    putLeafIfFree(world, x + dx, wy, z + dz, leaf, true);
                }
            }
        }
    }

    // ============ 5. 亚寒带泰加林：尖塔窄冠云杉（14~23 格高，冠窄层叠透光） ============
    private static void genBorealTaiga(StructureWorldAccess world, int sx, int sz, Random rng) {
        for (int i = 0; i < 68; i++) {
            int x = sx + rng.nextInt(24) - 4, z = sz + rng.nextInt(24) - 4;
            if (x < sx - 3 || x >= sx + 19 || z < sz - 3 || z >= sz + 19) continue;
            int y = findPlantGround(world, x, z, true);
            if (y < 0 || hasTrunkNear(world, x, y, z, 3)) continue;
            placeTallSpruce(world, x, y, z, 14 + rng.nextInt(10));
        }
    }

    private static void placeTallSpruce(StructureWorldAccess world, int x, int y, int z, int h) {
        BlockState log = Blocks.SPRUCE_LOG.getDefaultState();
        BlockState leaf = Blocks.SPRUCE_LEAVES.getDefaultState();
        for (int dy = 0; dy < h; dy++) putTrunk(world, x, y + dy, z, log);
        // 泰加林特征：下部枝条层较稀疏（透光），顶部呈尖塔密集锥形
        int crownBottom = y + Math.max(3, h / 5);
        int wy = crownBottom;
        int rad = 3;
        int step = 0;
        while (wy <= y + h + 1) {
            int r = (step % 3 == 0) ? 3 : ((step % 3 == 1) ? 2 : 1);
            if (wy > y + h - 2) r = 1;
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.abs(dx) == r && Math.abs(dz) == r && r > 1) continue;
                    if (dx == 0 && dz == 0 && wy < y + h) continue;
                    putLeafIfFree(world, x + dx, wy, z + dz, leaf, true);
                }
            }
            step++;
            wy++;
        }
        putLeafIfFree(world, x, y + h + 1, z, leaf, true);
        putLeafIfFree(world, x, y + h + 2, z, leaf, true);
    }

    // ============ 6. 高山岳桦林：强风压弯树干，顺风倾斜！丛生双干，小树冠 ============
    private static void genSubalpineErmanBirch(StructureWorldAccess world, int sx, int sz, Random rng) {
        // 先求该处主导风向（固定西北/西风压，风塑倾向东 +X 偏南 +Z）
        for (int i = 0; i < 30; i++) {
            int x = sx + rng.nextInt(22) - 3, z = sz + rng.nextInt(22) - 3;
            if (x < sx - 3 || x >= sx + 19 || z < sz - 3 || z >= sz + 19) continue;
            int y = findPlantGround(world, x, z, true);
            if (y < 0 || hasTrunkNear(world, x, y, z, 4)) continue;
            placeWindBentBirch(world, x, y, z, 6 + rng.nextInt(4), 2 + rng.nextInt(2), rng);
            // 丛生副干（岳桦常多干丛生）
            if (rng.nextBoolean()) {
                placeWindBentBirch(world, x + 1, y - 1, z + (rng.nextBoolean() ? 1 : -1), 5 + rng.nextInt(3), 1 + rng.nextInt(2), rng);
            }
        }
    }

    private static void placeWindBentBirch(StructureWorldAccess world, int x, int y, int z, int h, int bendDX, Random rng) {
        BlockState log = Blocks.BIRCH_LOG.getDefaultState();
        BlockState leaf = Blocks.BIRCH_LEAVES.getDefaultState();
        int topX = x;
        for (int dy = 0; dy < h; dy++) {
            // 高度到 1/2 后树干开始顺着风吹方向逐渐弯斜 +X
            int offsetX = (dy >= h / 2) ? (int) Math.round(((double) (dy - h / 2) / Math.max(1, h - h / 2)) * bendDX) : 0;
            int tx = x + offsetX;
            topX = tx;
            // 若拐弯处方块被跳过，补下方斜接原木
            if (dy > h / 2) putTrunk(world, tx - (offsetX > 0 ? 1 : 0), y + dy - 1, z, log);
            putTrunk(world, tx, y + dy, z, log);
        }
        // 顺风倾斜的小树冠
        for (int dx = -2; dx <= 3; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                for (int dy = -2; dy <= 1; dy++) {
                    if (dx * dx + dz * dz + dy * dy * 2 > 8) continue;
                    if (rng.nextInt(4) == 0 && (Math.abs(dx) == 2 || Math.abs(dz) == 2)) continue; // 风撕扯出的稀疏孔洞
                    putLeafIfFree(world, topX + dx, y + h + dy, z + dz, leaf, true);
                }
            }
        }
    }

    // ============ 7. 高山矮曲林：贴地扭曲匍匐、灌丛团块混生（真正林线边缘形态） ============
    private static void genAlpineKrummholz(StructureWorldAccess world, int sx, int sz, Random rng) {
        // 匍匐矮曲桦木团块（高 2~4 格、宽 4~6 格贴地铺展）
        for (int i = 0; i < 15; i++) {
            int x = sx + rng.nextInt(20) - 2, z = sz + rng.nextInt(20) - 2;
            int y = findPlantGround(world, x, z, true);
            if (y < 0) continue;
            // 低矮扭曲主干贴地斜走
            int tx = x;
            for (int dy = 0; dy < 3; dy++) {
                tx += (rng.nextBoolean() ? 1 : 0);
                putTrunk(world, tx, y + dy, z, Blocks.BIRCH_LOG.getDefaultState());
            }
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    if (Math.abs(dx) == 2 && Math.abs(dz) == 2) continue;
                    putLeafIfFree(world, tx + dx, y + 2, z + dz, Blocks.BIRCH_LEAVES.getDefaultState(), true);
                    if (Math.abs(dx) <= 1 && Math.abs(dz) <= 1) putLeafIfFree(world, tx + dx, y + 3, z + dz, Blocks.BIRCH_LEAVES.getDefaultState(), true);
                }
            }
        }
        // 高山杜鹃灌丛（原版杜鹃丛 azalea / flowering_azalea）点缀高山草甸
        for (int i = 0; i < 22; i++) {
            int x = sx + rng.nextInt(16), z = sz + rng.nextInt(16);
            int y = findPlantGround(world, x, z, true);
            if (y < 0) continue;
            BlockPos p = new BlockPos(x, y, z);
            if (world.getBlockState(p).isAir()) {
                BlockState az = (i % 3 == 0) ? Blocks.FLOWERING_AZALEA.getDefaultState() : Blocks.AZALEA.getDefaultState();
                world.setBlockState(p, az, 2);
            }
        }
    }

    // 苔原边缘矮灌丛（分散小灌丛不长高树）
    private static void genTundraShrub(StructureWorldAccess world, int sx, int sz, Random rng) {
        for (int i = 0; i < 20; i++) {
            int x = sx + rng.nextInt(16), z = sz + rng.nextInt(16);
            int y = findPlantGround(world, x, z, true);
            if (y < 0) continue;
            BlockPos p = new BlockPos(x, y, z);
            if (world.getBlockState(p).isAir() || world.getBlockState(p).isOf(Blocks.SNOW)) {
                world.setBlockState(p, (i % 4 == 0) ? Blocks.AZALEA.getDefaultState() : Blocks.SWEET_BERRY_BUSH.getDefaultState(), 2);
            }
        }
    }
}
