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
        private final ConcurrentHashMap<Long, ChunkOreData> map = new ConcurrentHashMap<>();

        public void put(ChunkOreData d) { map.put(d.chunkPos, d); }
        public ChunkOreData get(long pos) { return map.get(pos); }
        public void remove(long pos) { map.remove(pos); }
        public int size() { return map.size(); }
        public void clear() { map.clear(); }
        public Iterable<ChunkOreData> all() { return map.values(); }
        public Collection<Long> keys() { return map.keySet(); }
    }
}
