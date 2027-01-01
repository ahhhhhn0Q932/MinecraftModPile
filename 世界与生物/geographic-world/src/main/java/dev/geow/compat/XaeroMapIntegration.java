package dev.geow.compat;

import dev.geow.GeographicWorld;
import dev.geow.geo.LatitudeMath;
import dev.geow.geo.VegetationMath;
import dev.geow.world.GeoWorldParams;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.Text;

/**
 * Xaero's Minimap & World Map 适配（软依赖反射桥接）：
 * - 当装有 xaerominimap 时，自动在 Xaero 路径点列表里标记赤道(0°)、南北回归线(±23.5°)、南北极圈(±66.56°)及北极点(90°N)
 *   的纬度参考位置，玩家在 Xaero 小地图/世界地图(M 键)上可直接看到这些地理纬度线标牌；
 * - 玩家跨越南北纬关键气候界时，自动添加一次性「气候带里程碑」路标；
 * - 支持 /geo mark <名称> 在玩家当前坐标手动添加 Xaero 地理标记；
 * - 自动调整 Xaero 配置偏好：群系颜色模式（Biome Colors）让地理群系在地图上色彩分明。
 * 所有调用均通过反射+try-catch 包裹，未装 Xaero 或版本 API 变动时绝不崩溃。
 */
public final class XaeroMapIntegration {
    private XaeroMapIntegration() {}

    public static boolean isMinimapLoaded() { return FabricLoader.getInstance().isModLoaded("xaerominimap"); }
    public static boolean isWorldMapLoaded() { return FabricLoader.getInstance().isModLoaded("xaeroworldmap"); }

    public static String statusText() {
        if (!isMinimapLoaded() && !isWorldMapLoaded()) return "未安装 Xaero 地图";
        String mm = isMinimapLoaded() ? "小地图 ✓" : "";
        String wm = isWorldMapLoaded() ? "世界地图 ✓" : "";
        return ("已联动 Xaero " + mm + " " + wm).trim();
    }

    private static Object cachedSession = null;
    private static Method mGetCurrentWorld = null;
    private static Method mAddWaypointList = null;

    /** 获取 Xaero MinimapSession.getCurrentSession() */
    private static Object currentSession() {
        if (!isMinimapLoaded()) return null;
        try {
            if (cachedSession != null) {
                // 检查 session 是否还有效：直接每次重新取静态 getCurrentSession() 最稳（换服会换新实例）
            }
            Class<?> cls = Class.forName("xaero.common.XaeroMinimapSession", false, XaeroMapIntegration.class.getClassLoader());
            Method m = cls.getMethod("getCurrentSession");
            cachedSession = m.invoke(null);
            return cachedSession;
        } catch (Throwable t) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Object> waypointList() {
        try {
            Object session = currentSession();
            if (session == null) return null;
            Object mgr = session.getClass().getMethod("getWaypointsManager").invoke(session);
            if (mgr == null) return null;
            Object world = mgr.getClass().getMethod("getCurrentWorld").invoke(mgr);
            if (world == null) return null;
            // Xaero 24.x 精确链路：world.getCurrentSet().getList() → ArrayList<Waypoint>
            Method mGetSet = world.getClass().getMethod("getCurrentSet");
            Object set = mGetSet.invoke(world);
            if (set != null) {
                Object listObj = set.getClass().getMethod("getList").invoke(set);
                if (listObj instanceof List) return (List<Object>) listObj;
            }
            return null;
        } catch (Throwable t) {
            GeographicWorld.LOGGER.debug("[Geow-Xaero] 获取路标列表失败: {}", t.toString());
            return null;
        }
    }

    /**
     * 添加或更新一个指定唯一名称前缀的 Xaero 路标（若已有同名路标则移动位置，避免重复堆积）。
     */
    public static boolean upsertWaypoint(String name, String initials, int x, int y, int z, int argbColor) {
        if (!isMinimapLoaded()) return false;
        try {
            List<Object> list = waypointList();
            if (list == null) return false;
            ClassLoader cl = XaeroMapIntegration.class.getClassLoader();
            Class<?> wpCls = Class.forName("xaero.common.minimap.waypoints.Waypoint", false, cl);
            // 选择 (int,int,int,String,String,int) 6 参构造器，它内部会按 int color 自动映射颜色
            Constructor<?> ctor = wpCls.getConstructor(int.class, int.class, int.class, String.class, String.class, int.class);

            // 先查重：已有同名路标则更新坐标（通过 setX/setY/setZ）
            for (Object existing : list) {
                if (existing == null) continue;
                Object nm = wpCls.getMethod("getName").invoke(existing);
                if (name.equals(nm)) {
                    wpCls.getMethod("setX", int.class).invoke(existing, x);
                    wpCls.getMethod("setY", int.class).invoke(existing, y);
                    wpCls.getMethod("setZ", int.class).invoke(existing, z);
                    return true;
                }
            }
            Object wp = ctor.newInstance(x, y, z, name, initials, argbColor & 0xFFFFFF);
            list.add(wp);
            return true;
        } catch (Throwable t) {
            GeographicWorld.LOGGER.debug("[Geow-Xaero] 添加路径点失败（忽略）: {}", t.toString());
            return false;
        }
    }

    private record LatMark(double lat, String label, int color) {}

    /** 批量添加纬度参考线标记（基于当前玩家 x 位置，列出赤道、回归线、极圈、出生纬线标牌） */
    public static int markLatitudeLinesForPlayer(double playerX, GeoWorldParams p) {
        if (!isMinimapLoaded()) return 0;
        double polar = 90.0 - p.obliquityDeg;
        LatMark[] marks = {
            new LatMark(90.0, "北极点 90°N", 0x80E0FF),
            new LatMark(polar, String.format("北极圈 %.2f°N", polar), 0x66CCFF),
            new LatMark(p.spawnLatDeg, String.format("出生纬线 %.1f°", p.spawnLatDeg), 0xFFE066),
            new LatMark(23.5, "北回归线 23.5°N", 0xFFB84D),
            new LatMark(0.0, "赤道 0°", 0x55EE55),
            new LatMark(-23.5, "南回归线 23.5°S", 0xFFB84D),
            new LatMark(-polar, String.format("南极圈 %.2f°S", polar), 0x66CCFF)
        };
        int count = 0;
        for (LatMark m : marks) {
            double z = LatitudeMath.zOfLatitude(m.lat(), 1, p.cycleL, p.zOffset());
            int xi = (int) Math.round(playerX);
            int zi = (int) Math.round(z);
            if (upsertWaypoint(m.label(), initialsFor(m.label()), xi, 72, zi, m.color())) count++;
        }
        return count;
    }

    private static String initialsFor(String label) {
        if (label.contains("赤道")) return "赤";
        if (label.contains("回归")) return "归";
        if (label.contains("北极")) return "北";
        if (label.contains("南极")) return "南";
        if (label.contains("极")) return "极";
        return "纬";
    }

    public static void onLatitudeCrossed(String milestoneName, int x, int y, int z, int color) {
        upsertWaypoint(milestoneName, milestoneName.length() >= 1 ? milestoneName.substring(0, 1) : "地", x, y, z, color);
    }
}
