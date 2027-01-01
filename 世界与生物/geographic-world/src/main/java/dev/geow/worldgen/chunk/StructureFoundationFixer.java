package dev.geow.worldgen.chunk;

import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.Heightmap;
import net.minecraft.world.gen.StructureAccessor;
import net.minecraft.world.StructureWorldAccess;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.structure.Structure;

/**
 * 结构地形适配与地基加固器：
 * 1) 检测结构构件（原木、木板、木栅栏、石砖、圆石、陶瓦/砖、干草块等村庄常见建材）下方悬空的情况，
 *    从构件下方逐格向下填充「木支柱（下部自然木结构）或泥土/圆石地基层」直达下方实体地面（最大下探 28 格），
 *    使坡地上的村庄不再悬空，山坡上被埋的房屋下体支撑到底。
 * 2) 保留结构本体不变，不拆房子，只补支撑地基与下方填土。
 */
public final class StructureFoundationFixer {
    private StructureFoundationFixer() {}

    public static void stabilizeStructures(StructureWorldAccess world, Chunk chunk, StructureAccessor structures, int seaLevel) {
        int startX = chunk.getPos().getStartX(), startZ = chunk.getPos().getStartZ();
        BlockPos.Mutable pos = new BlockPos.Mutable();
        BlockPos.Mutable downPos = new BlockPos.Mutable();

        // 性能短路：本区块没有任何结构起点 → 直接返回，绝不全区块扫描 45 万次 getBlockState
        boolean anyStructure = false;
        for (var entry : chunk.getStructureStarts().values()) {
            if (entry != null && entry.hasChildren()) { anyStructure = true; break; }
        }
        if (!anyStructure) return;

        int minH = Integer.MAX_VALUE, maxH = 0;
        for (int x = 0; x < 16; x += 2)
            for (int z = 0; z < 16; z += 2) {
                int top = world.getTopY(net.minecraft.world.Heightmap.Type.WORLD_SURFACE_WG, startX + x, startZ + z);
                if (top > 0) { minH = Math.min(minH, top); maxH = Math.max(maxH, top); }
            }
        if (maxH <= 0) { minH = 68; maxH = 128; }
        int scanTop = Math.min(world.getTopY() - 2, maxH + 36);
        int scanBottom = Math.max(seaLevel + 1, minH - 4);

        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                int wx = startX + x, wz = startZ + z;
                for (int y = scanTop; y >= scanBottom; y--) {
                    BlockState st = world.getBlockState(pos.set(wx, y, wz));
                    if (!isStructureMaterial(st)) continue;
                    BlockState below = world.getBlockState(downPos.set(wx, y - 1, wz));
                    if (below.isAir() || below.getFluidState().isIn(net.minecraft.registry.tag.FluidTags.WATER)) {
                        boolean woodMat = st.isIn(BlockTags.LOGS) || st.isIn(BlockTags.PLANKS) || st.isOf(Blocks.OAK_FENCE);
                        int floorY = -1;
                        for (int dy = 1; dy <= 24; dy++) {
                            BlockState check = world.getBlockState(downPos.set(wx, y - 1 - dy, wz));
                            if (!check.isAir() && check.getFluidState().isEmpty()) { floorY = y - 1 - dy; break; }
                        }
                        if (floorY >= world.getBottomY() + 2) {
                            for (int fillY = y - 1; fillY > floorY; fillY--) {
                                BlockPos fp = new BlockPos(wx, fillY, wz);
                                BlockState curAt = world.getBlockState(fp);
                                if (curAt.isAir() || curAt.getFluidState().isIn(net.minecraft.registry.tag.FluidTags.WATER) || curAt.isIn(BlockTags.FLOWERS) || curAt.isOf(Blocks.GRASS)) {
                                    BlockState fillMat = (y - 1 - fillY < 4 && woodMat) ? st : ((fillY > floorY + 3) ? Blocks.DIRT.getDefaultState() : Blocks.COBBLESTONE.getDefaultState());
                                    world.setBlockState(fp, fillMat, 2);
                                } else break;
                            }
                        }
                    }
                }
            }
        }
    }

    private static boolean isStructureMaterial(BlockState st) {
        if (st.isAir()) return false;
        return st.isIn(BlockTags.PLANKS) || st.isOf(Blocks.OAK_LOG) || st.isOf(Blocks.SPRUCE_LOG) || st.isOf(Blocks.BIRCH_LOG)
                || st.isOf(Blocks.DARK_OAK_LOG) || st.isOf(Blocks.OAK_FENCE) || st.isOf(Blocks.SPRUCE_FENCE)
                || st.isOf(Blocks.COBBLESTONE) || st.isOf(Blocks.MOSSY_COBBLESTONE) || st.isOf(Blocks.STONE_BRICKS)
                || st.isOf(Blocks.BRICKS) || st.isOf(Blocks.HAY_BLOCK) || st.isOf(Blocks.COBBLED_DEEPSLATE)
                || st.isOf(Blocks.TERRACOTTA) || st.isOf(Blocks.SANDSTONE) || st.isOf(Blocks.CUT_SANDSTONE);
    }
}
