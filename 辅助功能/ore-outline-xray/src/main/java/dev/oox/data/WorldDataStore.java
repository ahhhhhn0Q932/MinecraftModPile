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
            loadInto(currentKey);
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
        return stores.computeIfAbsent(currentKey, k -> loadInto(k));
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
        try {
            Files.createDirectories(DIR);
            Map<String, Object> root = new HashMap<>();
            root.put("worldKey", key);
            root.put("tombstones", h.tombstones.snapshotForSave());
            Map<String, List<int[]>> chunks = new HashMap<>();
            for (long cp : h.store.keys()) {
                ChunkOreData d = h.store.get(cp);
                if (d == null) continue;
                List<int[]> list = new ArrayList<>();
                for (var e : d.byKind.entrySet()) {
                    for (ChunkOreData.OrePos p : e.getValue()) {
                        list.add(new int[]{p.x, p.y, p.z, e.getKey().ordinal()});
                    }
                }
                if (!list.isEmpty()) chunks.put(Long.toString(cp), list);
            }
            root.put("chunks", chunks);
            Path f = DIR.resolve(key + ".json");
            Files.writeString(f, GSON.toJson(root), StandardCharsets.UTF_8);
            h.dirty = false;
        } catch (IOException ignored) {
        }
    }

    @SuppressWarnings("unchecked")
    private static StoreHolder loadInto(String key) {
        StoreHolder existing = stores.get(key);
        if (existing != null) return existing;
        StoreHolder h = new StoreHolder();
        stores.put(key, h);
        try {
            Path f = DIR.resolve(key + ".json");
            if (!Files.exists(f)) return h;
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
                        h.store.put(new ChunkOreData(cp, byKind));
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
