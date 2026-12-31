package dev.oox.data;

/** 已挖除矿位黑名单：在纯预测模式下抑制已被玩家破坏的矿石回显。 */
public final class TombstoneTracker {
    private final java.util.HashSet<Long> positions = new java.util.HashSet<>();

    public static long pack(int x, int y, int z) {
        return ((long) x & 0x3FFFFFFL) << 38 | ((long) z & 0x3FFFFFFL) << 12 | (long) (y & 0xFFF);
    }

    public synchronized boolean isDead(int x, int y, int z) {
        return positions.contains(pack(x, y, z));
    }

    public synchronized void addDead(int x, int y, int z) {
        positions.add(pack(x, y, z));
        if (positions.size() > 262144) positions.clear(); // 有界保护
    }

    public synchronized void clear() {
        positions.clear();
    }
}
