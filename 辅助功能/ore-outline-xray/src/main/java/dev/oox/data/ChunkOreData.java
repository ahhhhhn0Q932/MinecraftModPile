package dev.oox.data;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 一个区块的矿石扫描/预测结果（不可变快照，整体替换以规避锁竞争）。 */
public final class ChunkOreData {
    public final long chunkPos;
    public final Map<OreKind, List<OrePos>> byKind;

    public ChunkOreData(long chunkPos, Map<OreKind, List<OrePos>> byKind) {
        this.chunkPos = chunkPos;
        this.byKind = byKind;
    }

    public boolean isEmpty() {
        for (List<OrePos> l : byKind.values()) if (!l.isEmpty()) return false;
        return true;
    }

    public int totalCount() {
        int n = 0;
        for (List<OrePos> l : byKind.values()) n += l.size();
        return n;
    }

    /** 世界绝对坐标下的矿点。 */
    public static final class OrePos {
        public final int x, y, z;
        public final OreKind kind;

        public OrePos(int x, int y, int z, OreKind kind) {
            this.x = x; this.y = y; this.z = z; this.kind = kind;
        }
    }

    public static final class Store {
        /** 内存中最多缓存的区块数据条目上限（1024 区块通常只占 ~5-15MB，硬封顶防止无限吃内存）。 */
        public static final int MAX_CHUNKS = 1024;
        private final ConcurrentHashMap<Long, ChunkOreData> map = new ConcurrentHashMap<>();

        public void put(ChunkOreData d) {
            putBounded(d);
        }

        public void putBounded(ChunkOreData d) {
            if (d == null) return;
            map.put(d.chunkPos, d);
            // 超过上限时快速淘汰一批（近似随机抽删 10%，比维护链表锁开销小且绝不卡线程）
            if (map.size() > MAX_CHUNKS) {
                int targetRemove = map.size() - MAX_CHUNKS + MAX_CHUNKS / 10;
                int removed = 0;
                for (Long key : map.keySet()) {
                    if (removed >= targetRemove) break;
                    if (!key.equals(d.chunkPos) && map.remove(key, map.get(key))) removed++;
                }
            }
        }

        public ChunkOreData get(long pos) { return map.get(pos); }
        public void remove(long pos) { map.remove(pos); }
        public int size() { return map.size(); }
        public void clear() { map.clear(); }
        public Iterable<ChunkOreData> all() { return map.values(); }
        public Collection<Long> keys() { return map.keySet(); }
    }
}
