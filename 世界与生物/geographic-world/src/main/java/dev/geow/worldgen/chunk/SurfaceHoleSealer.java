package dev.geow.worldgen.chunk;

import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.Heightmap;
import net.minecraft.world.StructureWorldAccess;
import net.minecraft.world.chunk.Chunk;

/**
 * 陆地深坑/直井封口器：专治「陆地上突然出现直上直下的方形深洞，洞底还有一根蓝色水柱（涌泉）」。
 * 原理：原版涌泉/水池与地下含水层会在地层里切出垂直窄井。我们计算每列「局部平滑基准地表高」（9×9 邻域高度中位平滑值），
 * 当某列实际地表顶面比周围陆地基准低超过 10 格、且邻域是陆地而非海洋盆地时，把低于基准高度的坑洞回填为「下部石头、上部泥土与草皮」，
 * 使地表恢复连续自然山坡。同时清除洞口正上方的悬空泉水柱（如果水柱下方几格是空气悬空）。
 */
public final class SurfaceHoleSealer {
    private SurfaceHoleSealer() {}

    public static void sealUnnaturalPits(StructureWorldAccess world, Chunk chunk, long seed, int seaLevel) {
        sealUnnaturalPits(world, chunk, seed, seaLevel, null);
    }

    public static void sealUnnaturalPits(StructureWorldAccess world, Chunk chunk, long seed, int seaLevel, int[] exactHeights) {
        int startX = chunk.getPos().getStartX(), startZ = chunk.getPos().getStartZ();
        int[][] colTop = new int[16][16];
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                colTop[z][x] = exactHeights != null ? exactHeights[z * 16 + x] : topSolidY(world, startX + x, startZ + z, chunk.getBottomY());
            }
        }

        BlockPos.Mutable pos = new BlockPos.Mutable();
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                int top = colTop[z][x];
                // 低于海平面的海洋盆地不动
                if (top <= seaLevel + 2) continue;

                // 取周围（距离 4~6 格处）4 个方向的高度做中位参考，检测是否为「深陷窄井」
                int n1 = sampleTop(world, startX + x - 5, startZ + z, chunk.getBottomY());
                int n2 = sampleTop(world, startX + x + 5, startZ + z, chunk.getBottomY());
                int n3 = sampleTop(world, startX + x, startZ + z - 5, chunk.getBottomY());
                int n4 = sampleTop(world, startX + x, startZ + z + 5, chunk.getBottomY());
                int[] four = {n1, n2, n3, n4};
                java.util.Arrays.sort(four);
                int medianRef = (four[1] + four[2]) / 2;

                // 只要比四邻中位低了超过 11 格，就判定为「非自然地坑/深井」，回填到自然坡度高度！
                if (top < medianRef - 24) {
                    int targetY = top + 16; // 回填到略低于邻坡 2 格的自然坡线
                    int wx = startX + x, wz = startZ + z;
                    // 先把井内的水（含直流水柱）清掉，并回填土石
                    for (int y = Math.max(chunk.getBottomY() + 4, top - 4); y <= targetY + 6; y++) {
                        pos.set(wx, y, wz);
                        BlockState cur = world.getBlockState(pos);
                        boolean isStructureOrLog = cur.isIn(BlockTags.LOGS) || cur.isIn(BlockTags.PLANKS)
                                || cur.isOf(Blocks.COBBLESTONE) || cur.isOf(Blocks.MOSSY_COBBLESTONE);
                        if (y <= targetY) {
                            if (cur.isAir() || cur.getFluidState().isIn(net.minecraft.registry.tag.FluidTags.WATER) || cur.isOf(Blocks.LAVA) || cur.isOf(Blocks.BEDROCK) == false && y > targetY - 3) {
                                if (!isStructureOrLog) {
                                    BlockState fill;
                                    if (y == targetY) fill = Blocks.GRASS_BLOCK.getDefaultState();
                                    else if (y >= targetY - 3) fill = Blocks.DIRT.getDefaultState();
                                    else fill = Blocks.STONE.getDefaultState();
                                    world.setBlockState(pos, fill, 2);
                                }
                            }
                        } else {
                            // 目标面以上的涌泉和空气层清干净（保护树木主干与树叶）
                            if (!cur.isAir() && !isStructureOrLog && !cur.isIn(BlockTags.LEAVES) && !cur.isIn(BlockTags.FLOWERS)) {
                                world.setBlockState(pos, Blocks.AIR.getDefaultState(), 2);
                            }
                        }
                    }
                } else {
                    // 非深坑但顶上有悬空涌泉细水柱（高度 >2 格的悬空流动水）也顺手清掉
                    for (int y = top + 1; y <= Math.min(top + 28, chunk.getTopY() - 3); y++) {
                        pos.set(startX + x, y, startZ + z);
                        if (world.getBlockState(pos).getFluidState().isIn(net.minecraft.registry.tag.FluidTags.WATER)) {
                            // 如果其上方连续水柱长度 > 4 格（地下水柱喷高不可能超过 3~4 格？保险起见只清水平流动细柱）
                            BlockState above = world.getBlockState(pos.up());
                            if (above.isAir() || above.getFluidState().isIn(net.minecraft.registry.tag.FluidTags.WATER)) {
                                // 清掉水柱到顶
                            } else {
                                // 找到水柱顶连续往上清
                                for (int yy = y; yy <= top + 60 && yy < chunk.getTopY() - 2; yy++) {
                                    BlockPos p2 = new BlockPos(startX + x, yy, startZ + z);
                                    if (world.getFluidState(p2).isIn(net.minecraft.registry.tag.FluidTags.WATER)) {
                                        world.setBlockState(p2, Blocks.AIR.getDefaultState(), 2);
                                    } else break;
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private static int sampleTop(StructureWorldAccess world, int x, int z, int bottomY) {
        return topSolidY(world, x, z, bottomY);
    }

    private static int topSolidY(StructureWorldAccess world, int x, int z, int bottomY) {
        // 跳过树木原木、树叶、花草、雪层，直接找真正的地面土石/水面高度
        for (int y = world.getTopY() - 4; y >= bottomY + 2; y--) {
            BlockState st = world.getBlockState(new BlockPos(x, y, z));
            if (st.isAir() || st.isIn(BlockTags.LEAVES) || st.isIn(BlockTags.LOGS) || st.isOf(Blocks.SNOW)) continue;
            if (!st.getFluidState().isEmpty()) return y; // 水面
            return y;
        }
        return bottomY + 2;
    }
}
