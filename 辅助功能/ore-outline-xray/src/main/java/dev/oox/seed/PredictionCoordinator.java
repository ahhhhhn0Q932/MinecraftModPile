package dev.oox.seed;

import dev.oox.data.ChunkOreData;
import dev.oox.data.OreKind;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.ChunkPos;

/**
 * 种子预测调度器：在单个后台线程按队列顺序预测区块，结果写入 Store。
 * 只在种子预测或混合模式下启用；同一时刻只允许一个预测任务在跑，避免 CPU 过载。
 */
public final class PredictionCoordinator {

    private final ChunkOreData.Store store = new ChunkOreData.Store();
    private final ConcurrentHashMap<Long, Boolean> queued = new ConcurrentHashMap<>();
    private final java.util.concurrent.ConcurrentLinkedQueue<Long> queue = new java.util.concurrent.ConcurrentLinkedQueue<>();
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "oox-seed-predictor");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY + 1);
        return t;
    });

    private volatile SeedOrePredictor.Session session;
    private volatile boolean[] enabledKinds = new boolean[OreKind.values().length];
    private final AtomicInteger version = new AtomicInteger();
    private final AtomicBoolean workerRunning = new AtomicBoolean(false);
    private volatile boolean active = false;

    public PredictionCoordinator() {
        java.util.Arrays.fill(enabledKinds, true);
    }

    public ChunkOreData.Store store() { return store; }
    public int version() { return version.get(); }
    public int pendingCount() { return queue.size(); }

    public void setEnabledKinds(boolean[] arr) {
        this.enabledKinds = arr;
    }

    /** 设置当前世界预测会话（null 表示不可预测/关闭）。 */
    public void setSession(SeedOrePredictor.Session session) {
        this.session = session;
        if (session == null) {
            queue.clear();
            queued.clear();
            store.clear();
            version.incrementAndGet();
        }
    }

    public SeedOrePredictor.Session session() { return session; }

    public void setActive(boolean active) {
        this.active = active;
        if (!active) {
            queue.clear();
            queued.clear();
        }
    }

    public void clear() {
        queue.clear();
        queued.clear();
        store.clear();
        version.incrementAndGet();
    }

    public void unload(long chunkPos) {
        queued.remove(chunkPos);
        if (store.get(chunkPos) != null) {
            store.remove(chunkPos);
            version.incrementAndGet();
        }
    }

    /** 请求预测一个区块（异步）。 */
    public void request(int cx, int cz) {
        if (!active || session == null) return;
        long key = ChunkPos.toLong(cx, cz);
        if (store.get(key) != null) return;
        if (queued.putIfAbsent(key, Boolean.TRUE) == null) {
            queue.add(key);
        }
        kick();
    }

    private void kick() {
        if (!workerRunning.compareAndSet(false, true)) return;
        try {
            executor.execute(this::drain);
        } catch (Throwable t) {
            workerRunning.set(false);
        }
    }

    private void drain() {
        try {
            while (active) {
                Long key = queue.poll();
                if (key == null) break;
                queued.remove(key);
                SeedOrePredictor.Session s = session;
                if (s == null || !active) break;
                int cx = (int) (key >> 32);
                int cz = (int) (long) key;
                try {
                    ChunkOreData data = SeedOrePredictor.predict(s, cx, cz, enabledKinds);
                    store.put(data);
                    version.incrementAndGet();
                } catch (Throwable t) {
                    org.slf4j.LoggerFactory.getLogger("OOX-Predict").warn("[OOX] 区块 ({},{}) 预测异常", cx, cz, t);
                    active = false; // 出错即停，避免刷屏并保留日志供诊断
                    
                }
            }
        } finally {
            workerRunning.set(false);
            if (active && !queue.isEmpty()) kick();
        }
    }

    /** 客户端每 tick 调用：把玩家附近未预测的区块加入队列。 */
    public void tick(MinecraftClient client, int radiusChunks) {
        if (!active || session == null || client.player == null) return;
        if (queue.size() > 64) return; // 积压保护
        int pcx = client.player.getBlockX() >> 4;
        int pcz = client.player.getBlockZ() >> 4;
        int r = Math.max(1, Math.min(16, radiusChunks));
        // 由近到远提交，保证玩家周围先出结果
        for (int ring = 0; ring <= r; ring++) {
            for (int dx = -ring; dx <= ring; dx++) {
                for (int dz = -ring; dz <= ring; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) continue;
                    int cx = pcx + dx;
                    int cz = pcz + dz;
                    long key = ChunkPos.toLong(cx, cz);
                    if (store.get(key) == null) request(cx, cz);
                }
            }
            if (ring >= 1) break; // 每 tick 只推进一圈，避免瞬间塞满
        }
    }
}
