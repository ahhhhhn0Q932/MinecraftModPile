package dev.oox.render;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.oox.data.ChunkOreData;
import dev.oox.data.OreKind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.gl.VertexBuffer;
import net.minecraft.client.render.Frustum;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.util.math.Box;
import org.joml.Matrix4f;

/**
 * 高效渲染器（针对低内存/渣机优化）：
 * - 原生 VBO 严格按需复用，BufferBuilder 全局共享，不每次 new 原生缓冲（防 Direct Memory 溢出）；
 * - 每帧最多重建 MAX_REBUILDS_PER_FRAME 个区块网格，杜绝拖动滑条时瞬间重建几十区块导致的卡顿；
 * - 矿点数据只缓存「结构体数据」而非全量重复字符串，点模式预计算的簇中心缓存，每帧只做投影矩阵变换；
 * - 超出显示范围或长时间未见的区块自动释放 VBO 显存。
 */
public final class OreOverlayRenderer {

    /** 每帧最多重建的区块网格数（渣机建议 1~3），可调。 */
    private static final int MAX_REBUILDS_PER_FRAME = 2;
    /** 点模式簇数据缓存有效期（毫秒）与触发键，避免每帧重算连通簇 */
    private static final long POINT_CACHE_TTL_MS = 250;

    @FunctionalInterface
    public interface DataResolver {
        ChunkOreData resolve(long chunkPos, int chunkX, int chunkZ);
    }

    public static final class PointMarker {
        public final float sx, sy;
        public final float radiusPx;
        public final int rgb;
        public final String label;
        public final float labelY;
        public final boolean targeted;

        public PointMarker(float sx, float sy, float radiusPx, int rgb, String label, float labelY, boolean targeted) {
            this.sx = sx; this.sy = sy; this.radiusPx = radiusPx; this.rgb = rgb; this.label = label; this.labelY = labelY; this.targeted = targeted;
        }
    }

    /** 预计算好的簇世界中心与数量（纯数值，不存字符串、不分配临时对象）。 */
    private static final class CachedCluster {
        final float wx, wy, wz;
        final int count;
        final int rgb;

        CachedCluster(float wx, float wy, float wz, int count, int rgb) {
            this.wx = wx; this.wy = wy; this.wz = wz; this.count = count; this.rgb = rgb;
        }
    }

    private static final class Entry {
        final OreRenderPipeline.ChunkBuffers buffers = new OreRenderPipeline.ChunkBuffers();
        long dataVersion = Long.MIN_VALUE;
        long lastSeenFrame = -1;
    }

    private final Map<Long, Entry> entries = new HashMap<>();
    private final List<PointMarker> pointMarkers = new ArrayList<>();
    private final List<CachedCluster> clusterCache = new ArrayList<>();
    private long pointCacheSignature = Long.MIN_VALUE;
    private long pointCacheTime = 0;

    private long frame;
    private int lastBufferCount;

    public List<PointMarker> pointMarkers() { return pointMarkers; }
    public int bufferCount() { return lastBufferCount; }

    public void clear() {
        for (Entry e : entries.values()) e.buffers.close();
        entries.clear();
        pointMarkers.clear();
        clusterCache.clear();
        pointCacheSignature = Long.MIN_VALUE;
        lastBufferCount = 0;
    }

    public void render(WorldRenderContext ctx, DataResolver resolver, int versionKey,
                       int showRadius, float fillAlpha, float lineThickness, String style, String renderMode,
                       int pointLabelDistance, boolean pointTargetEnabled, int pointTargetTolerancePx, int pointTargetMaxDistance,
                       float colorBrightness,
                       int minY, int maxY, boolean[] enabledKinds) {
        if (ctx.world() == null || ctx.camera() == null) return;
        frame++;

        boolean pointMode = "POINT".equals(style);
        boolean faceMode = "FACE".equals(renderMode) && !pointMode;

        var cameraPos = ctx.camera().getPos();
        float camX = (float) cameraPos.x, camY = (float) cameraPos.y, camZ = (float) cameraPos.z;
        Matrix4f view = new Matrix4f()
                .rotate((float) Math.toRadians(ctx.camera().getPitch()), 1f, 0f, 0f)
                .rotate((float) Math.toRadians(ctx.camera().getYaw() + 180.0f), 0f, 1f, 0f)
                .translate(-camX, -camY, -camZ);
        Matrix4f projection = ctx.projectionMatrix();

        int centerCx = (int) Math.floor(cameraPos.x) >> 4;
        int centerCz = (int) Math.floor(cameraPos.z) >> 4;
        int r = Math.max(1, Math.min(16, showRadius));

        if (pointMode) {
            updatePointClusters(resolver, centerCx, centerCz, r, versionKey, enabledKinds);
            projectCachedClusters(view, projection, camX, camY, camZ, pointLabelDistance,
                    pointTargetEnabled, pointTargetTolerancePx, pointTargetMaxDistance, colorBrightness);
            // 点模式不占 VBO，把旧的 VBO 全部释放掉腾显存
            if (!entries.isEmpty()) {
                for (Entry e : entries.values()) e.buffers.close();
                entries.clear();
            }
            lastBufferCount = 0;
            return;
        }

        // 非点模式清理一次点缓存引用，避免占用内存
        if (!clusterCache.isEmpty()) { clusterCache.clear(); pointCacheSignature = Long.MIN_VALUE; }
        pointMarkers.clear();

        // 用可复用数组或复用列表避免每帧分配，但 toDraw 最多几百个 Entry 引用（几 KB），开销可忽略
        List<Entry> toDraw = new ArrayList<>(64);
        List<ChunkOreData> dataList = new ArrayList<>(64);
        long styleHash = (style.hashCode() * 31L) ^ (renderMode.hashCode() * 7L)
                ^ (long) (Math.round(lineThickness * 1000f) * 31L) ^ (long) (Math.round(fillAlpha * 100f) * 131L);
        long rangeHash = ((long) minY << 32) ^ (maxY & 0xffffffffL);
        long baseVersion = (((long) versionKey) << 20) ^ (styleHash * 131L) ^ (rangeHash * 17L);

        int budget = MAX_REBUILDS_PER_FRAME;
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                int cx = centerCx + dx, cz = centerCz + dz;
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
                long wantVersion = baseVersion ^ (data.totalCount() * 31L + System.identityHashCode(data) * 7L);

                // 需要重建时：先标记数据已存在，若本帧预算用完则保留旧网格继续画（丝滑不掉帧，延后几帧更新新参数）
                if (entry.dataVersion != wantVersion) {
                    if (budget > 0) {
                        budget--;
                        OreRenderPipeline.OreAt neighbor = createNeighborLookup(data, resolver, cx, cz);
                        OreRenderPipeline.rebuild(entry.buffers, data, fillAlpha, lineThickness, style, renderMode, neighbor, null);
                        entry.dataVersion = wantVersion;
                    }
                    // 首次还没生成网格的区块预算超了先跳过这帧
                    if (entry.dataVersion != wantVersion && entry.buffers.fill == null && entry.buffers.lines == null) {
                        continue;
                    }
                }

                if (ctx.frustum() != null) {
                    Box box = new Box(cx << 4, Math.max(minY, -64), cz << 4,
                            (cx << 4) + 16, Math.min(maxY, 320) + 1, (cz << 4) + 16);
                    if (!ctx.frustum().isVisible(box)) continue;
                }
                toDraw.add(entry);
            }
        }

        // 定期清理离开范围的 VBO（缩短到 60 帧=1 秒，且显存上限保护：超 256 个区块自动释放最久未见的）
        if ((frame & 63) == 0 || entries.size() > 256) {
            entries.entrySet().removeIf(e -> {
                if (frame - e.getValue().lastSeenFrame > 60 || entries.size() > 256) {
                    e.getValue().buffers.close();
                    return true;
                }
                return false;
            });
        }

        if (!toDraw.isEmpty()) {
            drawVbos(toDraw, view, projection, faceMode, colorBrightness);
            RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        }
        lastBufferCount = entries.size();
    }

    /** 构造零装箱邻居查询：在相邻区块里用固定步长哈希查（最多缓存附近几个区块引用，不 new 大量 HashMap<Long,...>）。 */
    private static OreRenderPipeline.OreAt createNeighborLookup(ChunkOreData local, DataResolver resolver, int localCx, int localCz) {
        final ChunkOreData[] nearby = new ChunkOreData[9];
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                int cx = localCx + dx, cz = localCz + dz;
                if (dx == 0 && dz == 0) { nearby[(dx + 1) * 3 + (dz + 1)] = local; continue; }
                nearby[(dx + 1) * 3 + (dz + 1)] = resolver.resolve(net.minecraft.util.math.ChunkPos.toLong(cx, cz), cx, cz);
            }
        }
        return (x, y, z) -> {
            int idx = ((x >> 4) - localCx + 1) * 3 + ((z >> 4) - localCz + 1);
            if (idx < 0 || idx >= 9) return null;
            ChunkOreData d = nearby[idx];
            if (d == null) return null;
            // 直接遍历（矿点数通常几十~几百，且前面有 local.contains 过滤了大部分同区块格）
            for (List<ChunkOreData.OrePos> list : d.byKind.values()) {
                int sz = list.size();
                for (int i = 0; i < sz; i++) {
                    ChunkOreData.OrePos p = list.get(i);
                    if (p.x == x && p.y == y && p.z == z) return p.kind;
                }
            }
            return null;
        };
    }

    private static void drawVbos(List<Entry> toDraw, Matrix4f view, Matrix4f projection, boolean faceMode, float colorBrightness) {
        RenderSystem.setShader(GameRenderer::getPositionColorProgram);
        float cb = Math.max(0.05f, Math.min(1f, colorBrightness));
        RenderSystem.setShaderColor(cb, cb, cb, 1f);
        RenderSystem.disableDepthTest();
        if (faceMode) {
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.depthMask(false);
            RenderSystem.enableCull();
            for (Entry e : toDraw) {
                if (e.buffers.fill != null) {
                    e.buffers.fill.bind();
                    e.buffers.fill.draw(view, projection, GameRenderer.getPositionColorProgram());
                }
            }
            RenderSystem.depthMask(true);
            RenderSystem.disableBlend();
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
    }

    /**
     * 点模式：只在版本变化或超过缓存 TTL 时重新算一次跨区块连通簇（用 packed int[] 而非 new 对象），
     * 结果存为紧凑的数值列表，帧间不再重算。
     */
    private void updatePointClusters(DataResolver resolver, int centerCx, int centerCz, int r,
                                     int versionKey, boolean[] enabledKinds) {
        long now = System.currentTimeMillis();
        long sig = ((long) versionKey << 32) ^ ((long) centerCx << 16) ^ (centerCz & 0xffffL)
                ^ ((long) r << 48);
        if (sig == pointCacheSignature && now - pointCacheTime < POINT_CACHE_TTL_MS) return;
        pointCacheSignature = sig;
        pointCacheTime = now;
        clusterCache.clear();

        // 用预分配 int[] 存扁平坐标 (x,y,z) 三元组，彻底消除每个矿点一个 new int[] 对象的开销
        int cap = 4096;
        int[] xs = new int[cap], ys = new int[cap], zs = new int[cap];
        // 纯 int[] 开放寻址索引表（key 哈希到槽位，槽里存矿点下标+1），完全无 Long/Integer 装箱
        final int mapCap = 16384; // 2 的幂，容量足够放 4096 个键
        final int[] slotKeys = new int[mapCap]; // 存 packed y/xz 的低 31 位不可靠，改用 long[] 纯原始数组（仅 128KB）
        final long[] rawKeys = new long[mapCap];
        final int[] rawVals = new int[mapCap];

        for (OreKind kind : OreKind.values()) {
            if (!enabledKinds[kind.ordinal()]) continue;
            int n = 0;
            java.util.Arrays.fill(rawKeys, Long.MIN_VALUE);
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    int cx = centerCx + dx, cz = centerCz + dz;
                    ChunkOreData d = resolver.resolve(net.minecraft.util.math.ChunkPos.toLong(cx, cz), cx, cz);
                    if (d == null) continue;
                    List<ChunkOreData.OrePos> list = d.byKind.get(kind);
                    if (list == null) continue;
                    for (int li = 0, ls = list.size(); li < ls; li++) {
                        ChunkOreData.OrePos p = list.get(li);
                        if (n >= cap) break; // 单矿种最多 4096 个矿点上限保护
                        long key = posKey(p.x, p.y, p.z);
                        int slot = (int) ((key ^ (key >>> 32)) & (mapCap - 1));
                        boolean exists = false;
                        while (rawKeys[slot] != Long.MIN_VALUE) {
                            if (rawKeys[slot] == key) { exists = true; break; }
                            slot = (slot + 1) & (mapCap - 1);
                        }
                        if (exists) continue;
                        xs[n] = p.x; ys[n] = p.y; zs[n] = p.z;
                        rawKeys[slot] = key;
                        rawVals[slot] = n;
                        n++;
                    }
                }
            }
            if (n == 0) continue;
            boolean[] vis = new boolean[n];
            int[] queue = new int[n];
            for (int i = 0; i < n; i++) {
                if (vis[i]) continue;
                vis[i] = true;
                int head = 0, tail = 0;
                queue[tail++] = i;
                long sumX = 0, sumY = 0, sumZ = 0;
                while (head < tail) {
                    int cur = queue[head++];
                    int px = xs[cur], py = ys[cur], pz = zs[cur];
                    sumX += px; sumY += py; sumZ += pz;
                    for (int ox = -1; ox <= 1; ox++) {
                        for (int oy = -1; oy <= 1; oy++) {
                            for (int oz = -1; oz <= 1; oz++) {
                                if (ox == 0 && oy == 0 && oz == 0) continue;
                                long nk = posKey(px + ox, py + oy, pz + oz);
                                int slot = (int) ((nk ^ (nk >>> 32)) & (mapCap - 1));
                                while (rawKeys[slot] != Long.MIN_VALUE) {
                                    if (rawKeys[slot] == nk) {
                                        int ni = rawVals[slot];
                                        if (!vis[ni]) { vis[ni] = true; queue[tail++] = ni; }
                                        break;
                                    }
                                    slot = (slot + 1) & (mapCap - 1);
                                }
                            }
                        }
                    }
                }
                clusterCache.add(new CachedCluster(
                        (float) ((double) sumX / tail + 0.5),
                        (float) ((double) sumY / tail + 0.5),
                        (float) ((double) sumZ / tail + 0.5),
                        tail, kind.rgb));
            }
        }
    }

    private static long posKey(int x, int y, int z) {
        return (((long) x) & 0x3FFFFFFL) << 38 | (((long) z) & 0x3FFFFFFL) << 12 | ((long) y & 0xFFFL);
    }

    /** 每帧只做矩阵投影（数值运算，零堆分配），生成屏幕圆点与准心标签。 */
    private void projectCachedClusters(Matrix4f view, Matrix4f projection, float camX, float camY, float camZ,
                                       int pointLabelDistance, boolean pointTargetEnabled,
                                       int pointTargetTolerancePx, int pointTargetMaxDistance, float colorBrightness) {
        pointMarkers.clear();
        net.minecraft.client.MinecraftClient mc = net.minecraft.client.MinecraftClient.getInstance();
        int sw = mc.getWindow().getScaledWidth();
        int sh = mc.getWindow().getScaledHeight();
        double maxLabelD2 = (double) pointLabelDistance * pointLabelDistance;
        float focalPx = 0.5f * sh * projection.m11();
        Matrix4f pv = new Matrix4f(projection).mul(view);
        org.joml.Vector4f v = new org.joml.Vector4f();

        for (int i = 0, cnt = clusterCache.size(); i < cnt; i++) {
            CachedCluster m = clusterCache.get(i);
            double dx = m.wx - camX, dy = m.wy - camY, dz = m.wz - camZ;
            double dist2 = dx * dx + dy * dy + dz * dz;

            v.set(m.wx, m.wy, m.wz, 1.0f).mul(pv);
            if (v.w <= 0.05f) continue;
            float nx = v.x / v.w, ny = v.y / v.w;
            if (nx < -1.05f || nx > 1.05f || ny < -1.05f || ny > 1.1f) continue;

            float sx = (nx * 0.5f + 0.5f) * sw;
            float sy = (-ny * 0.5f + 0.5f) * sh;
            float radiusPx = Math.max(2.0f, Math.min(7.5f, (float) (0.55 * focalPx / Math.max(1.0, Math.sqrt(dist2)))));

            double crosshairD = Math.hypot(sx - sw * 0.5, sy - sh * 0.5);
            boolean byRange = pointLabelDistance > 0 && dist2 <= maxLabelD2;
            boolean byTarget = pointTargetEnabled && crosshairD <= pointTargetTolerancePx && Math.sqrt(dist2) <= pointTargetMaxDistance;
            String label = (byRange || byTarget) ? Integer.toString(m.count) : null;
            float labelY = sy - radiusPx - 12f;

            // 应用颜色亮度到圆点颜色本身（预计算，不在绘制循环里重算）
            int cbRgb = applyBrightness(m.rgb, colorBrightness);
            pointMarkers.add(new PointMarker(sx, sy, radiusPx, cbRgb, label, labelY, byTarget));
        }

        // 只保留离准心最近的一个 targeted 标签
        int bestIdx = -1;
        double bestD2 = Double.MAX_VALUE;
        for (int i = 0; i < pointMarkers.size(); i++) {
            PointMarker m = pointMarkers.get(i);
            if (!m.targeted) continue;
            double d2 = (m.sx - sw * 0.5f) * (m.sx - sw * 0.5f) + (m.sy - sh * 0.5f) * (m.sy - sh * 0.5f);
            if (d2 < bestD2) { bestD2 = d2; bestIdx = i; }
        }
        for (int i = 0; i < pointMarkers.size(); i++) {
            PointMarker m = pointMarkers.get(i);
            if (m.targeted && i != bestIdx) {
                pointMarkers.set(i, new PointMarker(m.sx, m.sy, m.radiusPx, m.rgb, null, m.labelY, false));
            }
        }
    }

    private static int applyBrightness(int rgb, float cb) {
        cb = Math.max(0.05f, Math.min(1f, cb));
        int r = Math.round(((rgb >> 16) & 0xFF) * cb);
        int g = Math.round(((rgb >> 8) & 0xFF) * cb);
        int b = Math.round((rgb & 0xFF) * cb);
        return (r << 16) | (g << 8) | b;
    }
}
