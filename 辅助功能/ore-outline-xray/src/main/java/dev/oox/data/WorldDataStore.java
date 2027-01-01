package dev.oox.data;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.oox.OreOutlineXray;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.util.math.ChunkPos;

/**
 * 按「世界标识」隔离并持久化保存扫描到的矿石数据。
 *
 * - 世界 key：单人取存档名（如 新的世界），多人取服务器地址；再附维度名，例如 `单人_新的世界_overworld`。
 * - 内存里用 ConcurrentHashMap 按世界 key 隔离存放，切换世界不会串数据。
 * - 落盘位置：config/ore_outline_xray/worlds/<worldKey>.json，方便玩家查看或清除。
 */
public final class WorldDataStore {

    private static final Gson GSON = new GsonBuilder().create();
    private static final Path DIR = Path.of("config", "ore_outline_xray", "worlds");

    private static final Map<String, StoreHolder> stores = new ConcurrentHashMap<>();
    private static volatile String currentKey = "default_overworld";
    private static volatile long lastSavedMs = 0;

    private static final class StoreHolder {
        final ChunkOreData.Store store = new ChunkOreData.Store();
        /** 墓碑黑名单也按世界隔离 */
        final TombstoneTracker tombstones = new TombstoneTracker();
        volatile boolean dirty = false;
    }

    private WorldDataStore() {}

    /** 根据当前客户端环境生成世界标识并切换到对应的 Store。 */
    public static synchronized String switchTo(String worldKey) {
        if (worldKey == null || worldKey.isEmpty()) worldKey = "default_overworld";
        worldKey = sanitize(worldKey);
        if (!worldKey.equals(currentKey)) {
            saveNow(currentKey);
            currentKey = worldKey;
            // 载入该世界的数据
            StoreHolder h = loadIntoStandalone(currentKey); StoreHolder prev = stores.putIfAbsent(currentKey, h);
            OreOutlineXray.notifyWorldStoreSwitched();
        }
        return currentKey;
    }

    public static String currentKey() { return currentKey; }

    private static String sanitize(String s) {
        return s.replaceAll("[^a-zA-Z0-9_\\-一-龥.]", "_");
    }

    public static ChunkOreData.Store store() {
        return holder().store;
    }

    public static TombstoneTracker tombstones() {
        return holder().tombstones;
    }

    public static int cachedWorldCount() { return stores.size(); }

    private static StoreHolder holder() {
        StoreHolder h = stores.get(currentKey);
        if (h != null) return h;
        // 修复：绝不在 computeIfAbsent 内部调用会执行 stores.put 的 loadInto（会抛 Recursive update 崩游戏）！
        StoreHolder loaded = loadIntoStandalone(currentKey);
        StoreHolder prev = stores.putIfAbsent(currentKey, loaded);
        return prev != null ? prev : loaded;
    }

    private static StoreHolder loadIntoStandalone(String key) {
        StoreHolder h = new StoreHolder();
        // 复用 loadInto 中的文件读取逻辑但不写 stores（loadInto 里第 144 行 put 对非 compute 外部调用是安全的，但为彻底隔离单独走本方法）
        return loadIntoInternal(key, h);
    }

    public static void markDirty() {
        StoreHolder h = stores.get(currentKey);
        if (h != null) h.dirty = true;
    }

    /** 每 tick 调用：若数据有变动且距上次保存超过 15 秒则自动落盘。 */
    public static void maybeAutoSave() {
        long now = System.currentTimeMillis();
        if (now - lastSavedMs < 15000) return;
        StoreHolder h = stores.get(currentKey);
        if (h != null && h.dirty) saveNow(currentKey);
    }

    public static void saveNow(String key) {
        StoreHolder h = stores.get(key);
        if (h == null || (!h.dirty && h.store.size() == 0)) return;
        lastSavedMs = System.currentTimeMillis();
        h.dirty = false;
        // 流式写出（JsonWriter 直接写文件流），不在堆内存里构建海量临时 List/int[] 对象图或巨型字符串，防 OOM
        try (com.google.gson.stream.JsonWriter w = new com.google.gson.stream.JsonWriter(
                Files.newBufferedWriter(DIR.resolve(key + ".json.tmp"), StandardCharsets.UTF_8))) {
            Files.createDirectories(DIR);
            w.beginObject();
            w.name("worldKey").value(key);
            w.name("tombstones").beginArray();
            int tc = 0;
            for (Long pk : h.tombstones.snapshotForSave()) {
                if (++tc > 65536) break; // 墓碑上限保护（6.5 万个以内）
                w.value(pk);
            }
            w.endArray();
            w.name("chunks").beginObject();
            int cc = 0;
            for (long cp : h.store.keys()) {
                ChunkOreData d = h.store.get(cp);
                if (d == null || d.isEmpty()) continue;
                if (++cc > 2048) break; // 每个世界文件最多写 2048 个区块，防超大文件与内存峰值
                w.name(Long.toString(cp)).beginArray();
                for (var e : d.byKind.entrySet()) {
                    int ord = e.getKey().ordinal();
                    for (ChunkOreData.OrePos p : e.getValue()) {
                        w.beginArray().value(p.x).value(p.y).value(p.z).value(ord).endArray();
                    }
                }
                w.endArray();
            }
            w.endObject();
            w.endObject();
            // 原子替换：先写 .tmp 再 move，避免写到一半崩溃导致存档文件损坏
            Path tmp = DIR.resolve(key + ".json.tmp");
            Path dst = DIR.resolve(key + ".json");
            try {
                Files.move(tmp, dst, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicErr) {
                Files.move(tmp, dst, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            try { Files.deleteIfExists(DIR.resolve(key + ".json.tmp")); } catch (IOException ignored) {}
        }
    }

    @SuppressWarnings("unchecked")
    private static StoreHolder loadIntoInternal(String key, StoreHolder h) {
        try {
            Path f = DIR.resolve(key + ".json");
            if (!Files.exists(f)) return h;
            if (Files.size(f) > 8 * 1024 * 1024) return h; // 超大缓存文件直接跳过，防反序列化 OOM
            Map<String, Object> root = GSON.fromJson(Files.readString(f, StandardCharsets.UTF_8), Map.class);
            if (root == null) return h;
            Object ts = root.get("tombstones");
            if (ts instanceof List<?> list) {
                for (Object o : list) {
                    try { h.tombstones.addDeadFromKey(((Number) o).longValue()); } catch (Exception ignored) {}
                }
            }
            Object ch = root.get("chunks");
            if (ch instanceof Map<?, ?> map) {
                for (var e : map.entrySet()) {
                    try {
                        long cp = Long.parseLong(String.valueOf(e.getKey()));
                        List<int[]> arr = (List<int[]>) e.getValue();
                        EnumMap<OreKind, List<ChunkOreData.OrePos>> byKind = new EnumMap<>(OreKind.class);
                        for (int[] row : arr) {
                            OreKind kind = OreKind.values()[row[3]];
                            byKind.computeIfAbsent(kind, k -> new ArrayList<>())
                                    .add(new ChunkOreData.OrePos(row[0], row[1], row[2], kind));
                        }
                        h.store.putBounded(new ChunkOreData(cp, byKind));
                    } catch (Exception ignored) {}
                }
            }
            h.dirty = false;
        } catch (Exception ignored) {
        }
        return h;
    }

    /** 清除当前世界缓存的扫描数据（不动手动预测结果）。 */
    public static void clearCurrent() {
        StoreHolder h = holder();
        h.store.clear();
        h.tombstones.clear();
        h.dirty = true;
        saveNow(currentKey);
    }
}
