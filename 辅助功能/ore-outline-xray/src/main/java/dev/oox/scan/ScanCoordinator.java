package dev.oox.scan;

import dev.oox.data.ChunkOreData;
import dev.oox.data.OreKind;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.world.chunk.WorldChunk;

/**
 * 扫描协调器：主线程按帧预算扫描区块（每 tick 最多处理若干区块），
 * 只读区块段数据，无跨线程访问风险；结果以不可变快照写入 Store。
 */
public final class ScanCoordinator {
    private final ChunkOreData.Store store = new ChunkOreData.Store();
    private final ArrayDeque<Long> queue = new ArrayDeque<>();
    private final java.util.HashSet<Long> queued = new java.util.HashSet<>();
    private int scanRadiusChunks = 4;
    private boolean[] enabledKinds = new boolean[OreKind.values().length];
    private int version = 0;
    private int scannedSinceVersion = 0;
    private static final int CHUNKS_PER_TICK = 2;

    public ScanCoordinator() {
        java.util.Arrays.fill(enabledKinds, true);
    }

    /** 返回当前世界专属的数据 Store（按世界隔离、持久化）。 */
    public ChunkOreData.Store store() { return dev.oox.data.WorldDataStore.store(); }
    public void setScanRadius(int r) { this.scanRadiusChunks = Math.max(1, Math.min(16, r)); }
    public int scanRadius() { return scanRadiusChunks; }
    public void setEnabledKinds(boolean[] arr) { this.enabledKinds = arr; }
    public int pendingCount() { return queue.size(); }
    public int scannedCount() { return store.size(); }
    public int version() { return version; }

    /** 清空内存队列（保留持久化的世界扫描数据）。 */
    public void clear() {
        clearQueueOnly();
    }

    public void clearQueueOnly() {
        queue.clear();
        queued.clear();
        version++;
    }

    public void clearLocalQueue() { clearQueueOnly(); }

    /** 提交区块扫描（带去重）。 */
    public void requestScan(WorldChunk chunk, int minY, int maxY) {
        if (chunk == null) return;
        long pos = chunk.getPos().toLong();
        if (queued.add(pos)) queue.addLast(pos);
    }

    /** 区块卸载清理。 */
    public void unload(long chunkPos) {
        queued.remove(chunkPos);
        queue.remove(chunkPos);
        ChunkOreData.Store s = store();
        if (s.get(chunkPos) != null) {
            s.remove(chunkPos);
            version++;
        }
    }

    /** 每客户端 tick 调用：按预算处理扫描队列。 */
    public void tick(MinecraftClient client, int minY, int maxY) {
        if (client.world == null) return;
        ClientWorld world = client.world;
        int budget = CHUNKS_PER_TICK;
        boolean changed = false;
        while (budget-- > 0 && !queue.isEmpty()) {
            long pos = queue.pollFirst();
            queued.remove(pos);
            net.minecraft.util.math.ChunkPos cp = new net.minecraft.util.math.ChunkPos(pos);
            WorldChunk chunk = world.getChunk(cp.x, cp.z);
            if (chunk == null) continue;
            ChunkOreData data = ChunkScanner.scan(chunk, minY, maxY, enabledKinds);
            store().put(data);
            dev.oox.data.WorldDataStore.markDirty();
            changed = true;
        }
        if (changed) {
            version++;
            scannedSinceVersion++;
        }
    }

    /** 重新扫描玩家周围已加载区块（由开关/配置变更触发）。 */
    public void rescanAround(MinecraftClient client, int minY, int maxY) {
        if (client.world == null || client.player == null) return;
        ClientWorld world = client.world;
        double camX = client.gameRenderer.getCamera().getPos().x;
        int pcx = ((int) Math.floor(camX)) >> 4;
        int pcz = ((int) Math.floor(client.gameRenderer.getCamera().getPos().z)) >> 4;
        int r = scanRadiusChunks;
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                WorldChunk chunk = world.getChunk(pcx + dx, pcz + dz);
                if (chunk != null) requestScan(chunk, minY, maxY);
            }
        }
    }
}
