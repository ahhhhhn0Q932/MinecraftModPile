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

    public synchronized java.util.Set<Long> snapshotForSave() {
        return new java.util.HashSet<>(positions);
    }

    public synchronized void addDeadFromKey(long packed) {
        int y = (int) (packed & 0xFFFL);
        if (y >= 2048) y -= 4096;
        int z = (int) ((packed >>> 12) & 0x3FFFFFFL);
        if (z >= (1 << 25)) z -= (1 << 26);
        int x = (int) ((packed >>> 38) & 0x3FFFFFFL);
        if (x >= (1 << 25)) x -= (1 << 26);
        positions.add(pack(x, y, z));
    }

    public synchronized void clear() {
        positions.clear();
    }
}
