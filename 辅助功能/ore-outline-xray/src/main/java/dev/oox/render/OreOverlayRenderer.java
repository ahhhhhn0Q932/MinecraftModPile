package dev.oox.render;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.oox.data.ChunkOreData;
import dev.oox.data.OreKind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.render.Frustum;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.gl.VertexBuffer;
import net.minecraft.util.math.Box;
import org.joml.Matrix4f;

/**
 * 世界渲染叠加层：在 WorldRenderEvents.LAST 绘制矿点 VBO（边框/面模式）。
 * 点模式使用屏幕空间 2D 圆点（由 HudRenderCallback 画圆贴图与 2D 数字，永远正对屏幕、圆形、开销极低）。
 */
public final class OreOverlayRenderer {

    @FunctionalInterface
    public interface DataResolver {
        ChunkOreData resolve(long chunkPos, int chunkX, int chunkZ);
    }

    /** 一个要在屏幕上绘制的点标记：圆点位置 + 2D 数量标签（同屏坐标基准，不会错位）。 */
    public static final class PointMarker {
        public final float sx, sy;       // 圆点中心的屏幕坐标（缩放后像素）
        public final float radiusPx;     // 圆点半径（随距离缩小）
        public final int rgb;            // 点颜色
        public final String label;       // 上方显示的数字文本（可为空表示不显示）
        public final float labelY;       // 标签顶部的屏幕 y
        public final boolean targeted;   // 是否为准心瞄准点（数字可高亮放大）

        public PointMarker(float sx, float sy, float radiusPx, int rgb, String label, float labelY, boolean targeted) {
            this.sx = sx; this.sy = sy; this.radiusPx = radiusPx; this.rgb = rgb; this.label = label; this.labelY = labelY; this.targeted = targeted;
        }
    }

    private static final class Entry {
        final OreRenderPipeline.ChunkBuffers buffers = new OreRenderPipeline.ChunkBuffers();
        long dataVersion = Long.MIN_VALUE;
        long lastSeenFrame = -1;
    }

    private final Map<Long, Entry> entries = new HashMap<>();
    private final List<PointMarker> pointMarkers = new ArrayList<>();
    private long frame;
    private int lastBufferCount;
    private static boolean loggedFirstDraw = false;

    public List<PointMarker> pointMarkers() { return pointMarkers; }
    public int bufferCount() { return lastBufferCount; }

    public void clear() {
        for (Entry e : entries.values()) e.buffers.close();
        entries.clear();
        pointMarkers.clear();
        lastBufferCount = 0;
    }

    public void render(WorldRenderContext ctx, DataResolver resolver, int versionKey,
                       int showRadius, float fillAlpha, float lineThickness, String style, String renderMode,
                       int pointLabelDistance, boolean pointTargetEnabled, int pointTargetTolerancePx, int pointTargetMaxDistance,
                       float colorBrightness,
                       int minY, int maxY, boolean[] enabledKinds) {
        if (ctx.world() == null || ctx.camera() == null) return;
        frame++;
        pointMarkers.clear();

        boolean pointMode = "POINT".equals(style);
        boolean faceMode = "FACE".equals(renderMode) && !pointMode;

        var cameraPos = ctx.camera().getPos();
        float camX = (float) cameraPos.x;
        float camY = (float) cameraPos.y;
        float camZ = (float) cameraPos.z;
        float pitch = ctx.camera().getPitch();
        float yaw = ctx.camera().getYaw();
        Matrix4f view = new Matrix4f()
                .rotate((float) Math.toRadians(pitch), 1f, 0f, 0f)
                .rotate((float) Math.toRadians(yaw + 180.0f), 0f, 1f, 0f)
                .translate(-camX, -camY, -camZ);
        Matrix4f projection = ctx.projectionMatrix();

        int centerCx = (int) Math.floor(cameraPos.x) >> 4;
        int centerCz = (int) Math.floor(cameraPos.z) >> 4;
        int r = Math.max(1, Math.min(32, showRadius));
        Frustum frustum = ctx.frustum();

        List<Entry> toDraw = new ArrayList<>();

        if (pointMode) {
            // 点模式：收集可见范围内所有矿点，按「同矿种 + 连通关系」跨区块合并成一个簇，再画 2D 圆点
            buildScreenPointMarkers(resolver, centerCx, centerCz, r, view, projection,
                    pointLabelDistance, pointTargetEnabled, pointTargetTolerancePx, pointTargetMaxDistance, enabledKinds);
            return; // 点模式完全不使用 VBO
        }

        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                int cx = centerCx + dx;
                int cz = centerCz + dz;
                long chunkPos = net.minecraft.util.math.ChunkPos.toLong(cx, cz);
                ChunkOreData data = resolver.resolve(chunkPos, cx, cz);
                if (data == null || data.isEmpty()) {
                    Entry old = entries.remove(chunkPos);
                    if (old != null) old.buffers.close();
                    continue;
                }
                Entry entry = entries.get(chunkPos);
                if (entry == null) {
                    entry = new Entry();
                    entry.buffers.chunkPos = chunkPos;
                    entries.put(chunkPos, entry);
                }
                entry.lastSeenFrame = frame;
                long styleHash = (style.hashCode() * 31L) ^ (renderMode.hashCode() * 7L)
                        ^ Math.round(lineThickness * 10000f) ^ (Math.round(fillAlpha * 1000f) << 24);
                long wantVersion = (((long) versionKey) << 32) ^ (data.totalCount() + data.hashCode() * 7L) ^ (styleHash * 31L);
                if (entry.dataVersion != wantVersion) {
                    final java.util.Map<Long, OreKind> nbCache = new java.util.HashMap<>();
                    OreRenderPipeline.OreAt neighbor = (x, y, z) -> {
                        long k = (((long) x & 0x3FFFFFFL) << 38) | (((long) z & 0x3FFFFFFL) << 12) | ((long) y & 0xFFFL);
                        if (nbCache.containsKey(k)) return nbCache.get(k);
                        OreKind v = findOreAt(data, resolver, x, y, z);
                        nbCache.put(k, v);
                        return v;
                    };
                    OreRenderPipeline.rebuild(entry.buffers, data, fillAlpha, lineThickness, style, renderMode, neighbor, null);
                    entry.dataVersion = wantVersion;
                }
                if (frustum != null) {
                    Box box = new Box(cx << 4, Math.max(minY, -64), cz << 4,
                            (cx << 4) + 16, Math.min(maxY, 320) + 1, (cz << 4) + 16);
                    if (!frustum.isVisible(box)) continue;
                }
                toDraw.add(entry);
            }
        }

        if ((frame & 63) == 0) {
            entries.entrySet().removeIf(e -> {
                if (frame - e.getValue().lastSeenFrame > 200) {
                    e.getValue().buffers.close();
                    return true;
                }
                return false;
            });
        }

        if (toDraw.isEmpty()) {
            lastBufferCount = entries.size();
            return;
        }

        // 严格模式：面渲染只画面，边框渲染只画线
        float[] prevColor = RenderSystem.getShaderColor();
        RenderSystem.setShader(GameRenderer::getPositionColorProgram);
        float cb = Math.max(0.05f, Math.min(1f, colorBrightness));
        RenderSystem.setShaderColor(cb, cb, cb, 1f);
        RenderSystem.disableDepthTest();

        if (faceMode) {
            RenderSystem.enableCull(); // 开启背面剔除减少重复绘制
            RenderSystem.disableBlend(); // 面半透明靠 alpha 写入而非叠加混色？保留透明叠加才像半透明
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.depthMask(false);
            for (Entry e : toDraw) {
                if (e.buffers.fill != null) {
                    e.buffers.fill.bind();
                    e.buffers.fill.draw(view, projection, GameRenderer.getPositionColorProgram());
                }
            }
            RenderSystem.depthMask(true);
            RenderSystem.disableBlend();
            RenderSystem.enableCull();
        } else {
            RenderSystem.disableBlend();
            RenderSystem.disableCull();
            for (Entry e : toDraw) {
                if (e.buffers.lines != null) {
                    e.buffers.lines.bind();
                    e.buffers.lines.draw(view, projection, GameRenderer.getPositionColorProgram());
                }
            }
        }
        VertexBuffer.unbind();

        RenderSystem.depthMask(true);
        RenderSystem.enableDepthTest();
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
        RenderSystem.setShaderColor(prevColor[0], prevColor[1], prevColor[2], prevColor[3]);
        lastBufferCount = entries.size();
    }

    /**
     * 点模式：收集玩家周围所有可见区块的矿点（按矿种聚合），用 26 邻域并查集合并成跨区块矿簇，
     * 把每个簇的几何中心投影到屏幕 2D 坐标，生成圆点 + 数量标签（同坐标基准，永远不会跑地下）。
     */
    private void buildScreenPointMarkers(DataResolver resolver, int centerCx, int centerCz, int r,
                                         Matrix4f view, Matrix4f projection, int pointLabelDistance,
                                         boolean pointTargetEnabled, int pointTargetTolerancePx, int pointTargetMaxDistance,
                                         boolean[] enabledKinds) {
        net.minecraft.client.MinecraftClient mc = net.minecraft.client.MinecraftClient.getInstance();
        double camX = mc.gameRenderer.getCamera().getPos().x;
        double camY = mc.gameRenderer.getCamera().getPos().y;
        double camZ = mc.gameRenderer.getCamera().getPos().z;
        int sw = mc.getWindow().getScaledWidth();
        int sh = mc.getWindow().getScaledHeight();
        // 屏幕高度一半 / tan(fov/2) 近似焦距像素（缩放后像素），使圆点半径严格随距离缩小
        float projScale = projection.m11();
        float focalPx = 0.5f * sh * projScale;
        double maxLabelD2 = (double) pointLabelDistance * pointLabelDistance;
        // view = R * T(-cam) 已含相机平移，传入矩阵的坐标应为「世界坐标」而不是「世界坐标 - cam」
        org.joml.Matrix4f pv = new Matrix4f(projection).mul(view);
        org.joml.Vector4f v = new org.joml.Vector4f();

        for (OreKind kind : OreKind.values()) {
            if (!enabledKinds[kind.ordinal()]) continue;
            List<int[]> pts = new ArrayList<>();
            java.util.HashSet<Long> seenPos = new java.util.HashSet<>();
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    int cx = centerCx + dx, cz = centerCz + dz;
                    ChunkOreData d = resolver.resolve(net.minecraft.util.math.ChunkPos.toLong(cx, cz), cx, cz);
                    if (d == null) continue;
                    List<ChunkOreData.OrePos> list = d.byKind.get(kind);
                    if (list == null) continue;
                    for (ChunkOreData.OrePos p : list) {
                        long k = (((long) p.x & 0x3FFFFFFL) << 38) | (((long) p.z & 0x3FFFFFFL) << 12) | ((long) p.y & 0xFFFL);
                        if (seenPos.add(k)) pts.add(new int[]{p.x, p.y, p.z});
                    }
                }
            }
            if (pts.isEmpty()) continue;
            int n = pts.size();
            boolean[] vis = new boolean[n];
            Map<Long, Integer> idx = new HashMap<>(n * 2);
            for (int i = 0; i < n; i++) {
                int[] p = pts.get(i);
                idx.put((((long) p[0] & 0x3FFFFFFL) << 38) | (((long) p[2] & 0x3FFFFFFL) << 12) | ((long) p[1] & 0xFFFL), i);
            }
            int[] queue = new int[n];
            for (int i = 0; i < n; i++) {
                if (vis[i]) continue;
                vis[i] = true;
                int head = 0, tail = 0;
                queue[tail++] = i;
                long sumX = 0, sumY = 0, sumZ = 0;
                while (head < tail) {
                    int[] p = pts.get(queue[head++]);
                    sumX += p[0]; sumY += p[1]; sumZ += p[2];
                    for (int ox = -1; ox <= 1; ox++) {
                        for (int oy = -1; oy <= 1; oy++) {
                            for (int oz = -1; oz <= 1; oz++) {
                                if (ox == 0 && oy == 0 && oz == 0) continue;
                                long k = (((long) (p[0] + ox) & 0x3FFFFFFL) << 38)
                                        | (((long) (p[2] + oz) & 0x3FFFFFFL) << 12)
                                        | ((long) (p[1] + oy) & 0xFFFL);
                                Integer ni = idx.get(k);
                                if (ni != null && !vis[ni]) {
                                    vis[ni] = true;
                                    queue[tail++] = ni;
                                }
                            }
                        }
                    }
                }
                float cxw = (float) ((double) sumX / tail + 0.5);
                float cyw = (float) ((double) sumY / tail + 0.5);
                float czw = (float) ((double) sumZ / tail + 0.5);

                double dx = cxw - camX, dy = cyw - camY, dz = czw - camZ;
                double dist2 = dx * dx + dy * dy + dz * dz;
                double dist = Math.sqrt(dist2);

                // 把点的中心投影到相机空间（view = R * T(-cam)）再乘 projection，拿到精确的屏幕像素坐标
                v.set(cxw, cyw, czw, 1.0f);
                v.mul(pv);
                if (v.w <= 0.05f) continue; // 在身后
                float nx = v.x / v.w, ny = v.y / v.w;
                if (nx < -1.05f || nx > 1.05f || ny < -1.05f || ny > 1.1f) continue; // 屏幕外

                // GUI 缩放后的像素坐标（DrawContext 用的是 scaled 像素，此处 pv 投影出来就是 -1..1 NDC，转成 scaled 像素即可）
                float sx = (nx * 0.5f + 0.5f) * sw;
                float sy = (-ny * 0.5f + 0.5f) * sh;

                // 半径：近处约 5 个屏幕像素，远处按比例缩小，最小 1.5 像素
                float radiusPx = Math.max(2.0f, Math.min(7.5f, (float) (0.55 * focalPx / Math.max(1.0, dist))));

                double screenCenterX = mc.getWindow().getScaledWidth() * 0.5;
                double screenCenterY = mc.getWindow().getScaledHeight() * 0.5;
                double crosshairD = Math.hypot(sx - screenCenterX, sy - screenCenterY);

                boolean showByRange = pointLabelDistance > 0 && dist2 <= maxLabelD2;
                boolean showByTarget = pointTargetEnabled && crosshairD <= pointTargetTolerancePx
                        && dist <= pointTargetMaxDistance;

                String label = null;
                float labelY = sy - radiusPx - 12f;
                if (showByRange || showByTarget) {
                    label = String.valueOf(tail);
                }
                pointMarkers.add(new PointMarker(sx, sy, radiusPx, kind.rgb, label, labelY, showByTarget));
            }
        }

        // 屏幕防重叠：太靠近的点，只保留最靠近玩家优先的标签（点本身全部画）
        // 简单处理：标签按屏幕格子去重（同 16x10 格内只留第一个）
        // 只保留「最靠近屏幕准星」的唯一一个 targeted 标签，其余候选点全部取消准心高亮
        int bestIdx = -1;
        double bestScreenD2 = Double.MAX_VALUE;
        double scx = sw * 0.5, scy = sh * 0.5;
        for (int i = 0; i < pointMarkers.size(); i++) {
            PointMarker m = pointMarkers.get(i);
            if (!m.targeted) continue;
            double d2 = (m.sx - scx) * (m.sx - scx) + (m.sy - scy) * (m.sy - scy);
            if (d2 < bestScreenD2) { bestScreenD2 = d2; bestIdx = i; }
        }
        for (int i = 0; i < pointMarkers.size(); i++) {
            PointMarker m = pointMarkers.get(i);
            if (m.targeted && i != bestIdx) {
                pointMarkers.set(i, new PointMarker(m.sx, m.sy, m.radiusPx, m.rgb, null, m.labelY, false));
            }
        }

        // 普通标签防重叠（准心标签优先保留）
        pointMarkers.sort((a, b) -> Boolean.compare(b.targeted, a.targeted));
        java.util.Set<Long> occupied = new java.util.HashSet<>();
        for (int i = 0; i < pointMarkers.size(); i++) {
            PointMarker m = pointMarkers.get(i);
            if (m.label == null || m.targeted) continue;
            long cell = (long) ((int) (m.sx / 16)) * 100000L + (int) (m.labelY / 10);
            if (!occupied.add(cell)) {
                pointMarkers.set(i, new PointMarker(m.sx, m.sy, m.radiusPx, m.rgb, null, m.labelY, false));
            }
        }
    }

    private OreKind findOreAt(ChunkOreData local, DataResolver resolver, int x, int y, int z) {
        OreKind inLocal = oreInData(local, x, y, z);
        if (inLocal != null) return inLocal;
        int cx = x >> 4, cz = z >> 4;
        long cp = net.minecraft.util.math.ChunkPos.toLong(cx, cz);
        if (local != null && local.chunkPos == cp) return null;
        ChunkOreData d = resolver.resolve(cp, cx, cz);
        return d == null ? null : oreInData(d, x, y, z);
    }

    private OreKind oreInData(ChunkOreData d, int x, int y, int z) {
        if (d == null) return null;
        for (List<ChunkOreData.OrePos> list : d.byKind.values()) {
            for (ChunkOreData.OrePos p : list) {
                if (p.x == x && p.y == y && p.z == z) return p.kind;
            }
        }
        return null;
    }
}
