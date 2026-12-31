package dev.oox.scan;

import dev.oox.data.ChunkOreData;
import dev.oox.data.OreKind;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.PalettedContainer;
import net.minecraft.world.chunk.WorldChunk;

/**
 * 区块扫描器：纯数据提取，在后台线程运行。
 * 1) 调色板预判：整段不含目标矿则直接跳过。
 * 2) 命中后按索引遍历 4096 格，不生成 BlockPos 对象。
 */
public final class ChunkScanner {

    private ChunkScanner() {}

    public static OreKind oreKind(Block block) {
        return OreKind.of(block);
    }

    public static ChunkOreData scan(WorldChunk chunk, int minY, int maxY, boolean[] enabledKinds) {
        int chunkX = chunk.getPos().x;
        int chunkZ = chunk.getPos().z;
        long chunkPos = chunk.getPos().toLong();
        int baseX = chunkX << 4;
        int baseZ = chunkZ << 4;

        ChunkSection[] sections = chunk.getSectionArray();
        int bottomSectionCoord = chunk.getBottomSectionCoord();

        EnumMap<OreKind, List<ChunkOreData.OrePos>> result = new EnumMap<>(OreKind.class);

        for (int si = 0; si < sections.length; si++) {
            ChunkSection section = sections[si];
            if (section == null || section.isEmpty()) continue;
            int sectionY = (bottomSectionCoord + si) << 4;
            if (sectionY + 15 < minY || sectionY > maxY) continue;

            PalettedContainer<BlockState> container = section.getBlockStateContainer();
            boolean hasCandidate = container.hasAny((state) -> {
                OreKind k = OreKind.of(state.getBlock());
                return k != null && enabledKinds[k.ordinal()];
            });
            if (!hasCandidate) continue;

            for (int y = 0; y < 16; y++) {
                int wy = sectionY + y;
                if (wy < minY || wy > maxY) continue;
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        BlockState st = container.get(x, y, z);
                        OreKind kind = OreKind.of(st.getBlock());
                        if (kind == null || !enabledKinds[kind.ordinal()]) continue;
                        result.computeIfAbsent(kind, k -> new ArrayList<>())
                                .add(new ChunkOreData.OrePos(baseX + x, wy, baseZ + z, kind));
                    }
                }
            }
        }
        return new ChunkOreData(chunkPos, result);
    }
}
