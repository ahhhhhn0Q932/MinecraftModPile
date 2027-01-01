package dev.geow.world;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 记录本次「创建新的世界」提交的参数，服务端 Overworld 初始化完成后按世界名精准落盘锁定。 */
public final class PendingWorldLock {
    private PendingWorldLock() {}

    public static final class Pending {
        public final GeoWorldParams params;
        public final String worldName;
        public final long createdAt = System.currentTimeMillis();
        Pending(GeoWorldParams p, String name) { this.params = p; this.worldName = name; }
    }

    private static volatile Pending pending = null;
    private static final Map<String, Boolean> alreadyLockedSessions = new ConcurrentHashMap<>();

    public static void stash(GeoWorldParams params, String worldName) {
        pending = new Pending(params, worldName);
    }

    public static Pending consumeForSession(String dirName, String levelName) {
        Pending p = pending;
        if (p == null) return null;
        if (System.currentTimeMillis() - p.createdAt > 10 * 60 * 1000L) { pending = null; return null; }
        if (dirName != null && (dirName.equalsIgnoreCase(levelName) || dirName.startsWith(levelName))) {
            return p;
        }
        // 单人模式世界名匹配宽松（Minecraft 世界目录名等于 levelName）
        if (levelName != null && levelName.equals(p.worldName)) {
            return p;
        }
        return null;
    }

    public static Pending pendingSnapshot() { return pending; }
    public static void clearPending() { pending = null; }

    public static boolean markLockedOnce(String sessionDirName) {
        return alreadyLockedSessions.putIfAbsent(sessionDirName, Boolean.TRUE) == null;
    }
}
