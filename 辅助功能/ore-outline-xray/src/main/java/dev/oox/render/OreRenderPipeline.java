package dev.oox.render;

import dev.oox.data.ChunkOreData;
import dev.oox.data.OreKind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.client.gl.VertexBuffer;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;

/**
 * 渲染管线：把矿点数据转换成 VBO（完全不依赖 Sodium）。
 *
 * 严格分离边框与面：
 * - renderMode = BORDER：只画线框（fill buffer 强制不生成）
 * - renderMode = FACE：只画面（用贪心网格合并外露面，不生成线框）
 * - style = POINT：画圆球点（面 buffer），不画外框线，数量标签交给 Overlay 跨区块合并后用 2D 文字绘制
 */
public final class OreRenderPipeline {

    private static final float INNER = 0.015f;

    // 复用的全局构建器（BufferBuilder 内部直接内存缓冲可复用，绝不每次 new 分配 Direct Buffer！）
    private static BufferBuilder fillBuilder;
    private static BufferBuilder lineBuilder;
    private static BufferBuilder getFillBuilder() {
        if (fillBuilder == null) fillBuilder = new BufferBuilder(128 * 1024);
        return fillBuilder;
    }
    private static BufferBuilder getLineBuilder() {
        if (lineBuilder == null) lineBuilder = new BufferBuilder(128 * 1024);
        return lineBuilder;
    }

    private OreRenderPipeline() {}

    @FunctionalInterface
    public interface OreAt {
        OreKind get(int x, int y, int z);
    }

    /** 矿簇标记（世界方块坐标中心 + 数量 + 矿种）。 */
    public static final class ClusterMark {
        public final int x, y, z, count;
        public final OreKind kind;

        public ClusterMark(int x, int y, int z, int count, OreKind kind) {
            this.x = x; this.y = y; this.z = z; this.count = count; this.kind = kind;
        }
    }

    public static final class ChunkBuffers {
        public VertexBuffer fill;
        public VertexBuffer lines;
        public long chunkPos;

        public void close() {
            if (fill != null) { fill.close(); fill = null; }
            if (lines != null) { lines.close(); lines = null; }
        }
    }

    public static void rebuild(ChunkBuffers target, ChunkOreData data,
                               float fillAlpha, float lineThickness, String style, String renderMode,
                               OreAt lookup, List<ClusterMark> marksOut) {
        if (data == null || data.isEmpty()) {
            target.close();
            if (marksOut != null) marksOut.clear();
            return;
        }

        boolean pointMode = "POINT".equals(style);
        boolean faceMode = "FACE".equals(renderMode) && !pointMode;
        boolean veinBox = "VEIN_BOX".equals(style);
        boolean perBlock = "PER_BLOCK".equals(style);

        if (marksOut != null) marksOut.clear();

        // 面 buffer：复用全局 builder，边框模式完全不用（零分配）
        BufferBuilder fillBb = null;
        boolean hasFill = false;
        if (faceMode) {
            fillBb = getFillBuilder();
            fillBb.begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR);
        }

        // 线框 buffer：复用全局 builder
        BufferBuilder lineBb = null;
        if (!faceMode && !pointMode) {
            lineBb = getLineBuilder();
            lineBb.begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR);
        }

        if (pointMode) {
            // 点模式不生成任何 VBO，由屏幕 2D 绘制
        } else if (faceMode) {
            // 面渲染：贪心网格合并矿簇外露面，不画线框
            for (Map.Entry<OreKind, List<ChunkOreData.OrePos>> e : data.byKind.entrySet()) {
                OreKind kind = e.getKey();
                float[] col = unpack(kind.rgb);
                // 提亮配色，防止煤等深色矿变成一团黑；不透明度下限 0.55
                float fr = col[0] * 0.35f + 0.65f;
                float fg = col[1] * 0.35f + 0.65f;
                float fb = col[2] * 0.35f + 0.65f;
                float fa = Math.max(fillAlpha, 0.6f);
                greedyFaces(fillBb, e.getValue(), kind, lookup, fr, fg, fb, fa);
                hasFill = true;
            }
        } else if (lineBb != null) {
            // 纯线框模式：不画任何填充面！
            if (veinBox) {
                for (Map.Entry<OreKind, List<ChunkOreData.OrePos>> e : data.byKind.entrySet()) {
                    float[] col = unpack(e.getKey().rgb);
                    drawVeinBoxes(lineBb, e.getValue(), lineThickness, col[0], col[1], col[2]);
                }
            } else if (perBlock) {
                for (Map.Entry<OreKind, List<ChunkOreData.OrePos>> e : data.byKind.entrySet()) {
                    float[] col = unpack(e.getKey().rgb);
                    for (ChunkOreData.OrePos ore : e.getValue()) {
                        drawPreciseEdges(lineBb, ore.x, ore.y, ore.z, lineThickness, col[0], col[1], col[2]);
                    }
                }
            } else {
                // 矿簇贴合描边 + 贪心合并：先把外露面合并成大矩形，只画每个大矩形的 4 条外框线，
                // 相邻矿块之间的内部框线全部消失，得到的轮廓严格贴合矿簇阶梯外形。
                for (Map.Entry<OreKind, List<ChunkOreData.OrePos>> e : data.byKind.entrySet()) {
                    OreKind kind = e.getKey();
                    float[] col = unpack(kind.rgb);
                    greedyOutline(lineBb, e.getValue(), kind, lookup, lineThickness, col[0], col[1], col[2]);
                }
            }
        }

        upload(fillBb, hasFill, target, true);
        upload(lineBb, lineBb != null, target, false);
    }

    private static void upload(BufferBuilder bb, boolean nonEmpty, ChunkBuffers target, boolean isFill) {
        if (bb == null) {
            if (isFill && target.fill != null) { target.fill.close(); target.fill = null; }
            if (!isFill && target.lines != null) { target.lines.close(); target.lines = null; }
            return;
        }
        BufferBuilder.BuiltBuffer built = bb.endNullable();
        if (isFill) {
            if (nonEmpty && built != null) {
                if (target.fill == null) target.fill = new VertexBuffer(VertexBuffer.Usage.STATIC);
                target.fill.bind();
                target.fill.upload(built);
                VertexBuffer.unbind();
            } else {
                if (built != null) built.release();
                if (target.fill != null) { target.fill.close(); target.fill = null; }
            }
        } else {
            if (built != null && !built.isEmpty()) {
                if (target.lines == null) target.lines = new VertexBuffer(VertexBuffer.Usage.STATIC);
                target.lines.bind();
                target.lines.upload(built);
                VertexBuffer.unbind();
            } else {
                if (built != null) built.release();
                if (target.lines != null) { target.lines.close(); target.lines = null; }
            }
        }
    }

    private static float[] unpack(int rgb) {
        return new float[]{
                ((rgb >> 16) & 0xFF) / 255f,
                ((rgb >> 8) & 0xFF) / 255f,
                (rgb & 0xFF) / 255f
        };
    }

    private static long posKey(int x, int y, int z) {
        return (((long) x) & 0x3FFFFFFL) << 38 | (((long) z) & 0x3FFFFFFL) << 12 | ((long) y & 0xFFFL);
    }

    private static FastSet localSet(List<ChunkOreData.OrePos> list) {
        FastSet s = new FastSet(list.size());
        for (ChunkOreData.OrePos p : list) s.add(posKey(p.x, p.y, p.z));
        return s;
    }

    /** 零装箱的轻量开放寻址集合（int 哈希数组，用完即弃，只分配一个 long[]）。 */
    public static final class FastSet {
        private final long[] table;
        private final int mask;
        FastSet(int expected) {
            int cap = 16;
            while (cap < expected * 2 + 16) cap <<= 1;
            table = new long[cap];
            java.util.Arrays.fill(table, Long.MIN_VALUE);
            mask = cap - 1;
        }
        private static int hash(long k) {
            long h = (k ^ (k >>> 33)) * 0xff51afd7ed558ccdL;
            h ^= (h >>> 33);
            return (int) (h & 0x7fffffff);
        }
        public void add(long k) {
            int i = hash(k) & mask;
            while (table[i] != Long.MIN_VALUE) {
                if (table[i] == k) return;
                i = (i + 1) & mask;
            }
            table[i] = k;
        }
        public boolean contains(long k) {
            int i = hash(k) & mask;
            while (table[i] != Long.MIN_VALUE) {
                if (table[i] == k) return true;
                i = (i + 1) & mask;
            }
            return false;
        }
    }

    private static boolean sameOre(int x, int y, int z, OreKind kind, FastSet local, OreAt lookup) {
        if (local.contains(posKey(x, y, z))) return true;
        if (lookup != null) {
            try {
                return kind == lookup.get(x, y, z);
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    // ==================== 圆点 ====================

    /** 用 10×5 经纬球（退化四边形拼三角形）画圆球，从任何角度看都是圆。 */
    private static void drawSpherePoint(BufferBuilder bb, float cx, float cy, float cz, float r,
                                        float cr, float cg, float cb, float a) {
        int lon = 10, lat = 5;
        float[][] pts = new float[(lat + 1) * lon][3];
        for (int i = 0; i <= lat; i++) {
            double theta = Math.PI * i / lat; // 0..PI
            float st = (float) Math.sin(theta), ct = (float) Math.cos(theta);
            for (int j = 0; j < lon; j++) {
                double phi = 2 * Math.PI * j / lon;
                int idx = i * lon + j;
                pts[idx][0] = cx + r * st * (float) Math.cos(phi);
                pts[idx][1] = cy + r * ct;
                pts[idx][2] = cz + r * st * (float) Math.sin(phi);
            }
        }
        for (int i = 0; i < lat; i++) {
            for (int j = 0; j < lon; j++) {
                int j2 = (j + 1) % lon;
                float[] p00 = pts[i * lon + j];
                float[] p10 = pts[i * lon + j2];
                float[] p11 = pts[(i + 1) * lon + j2];
                float[] p01 = pts[(i + 1) * lon + j];
                if (i == 0) {
                    tri(bb, cx, cy + r, cz, p11[0], p11[1], p11[2], p01[0], p01[1], p01[2], cr, cg, cb, a);
                } else if (i == lat - 1) {
                    tri(bb, p00[0], p00[1], p00[2], cx, cy - r, cz, p10[0], p10[1], p10[2], cr, cg, cb, a);
                } else {
                    quad(bb, p00[0], p00[1], p00[2], p10[0], p10[1], p10[2],
                            p11[0], p11[1], p11[2], p01[0], p01[1], p01[2], cr, cg, cb, a);
                }
            }
        }
    }

    private static void tri(BufferBuilder bb, float x0, float y0, float z0,
                            float x1, float y1, float z1, float x2, float y2, float z2,
                            float r, float g, float b, float a) {
        bb.vertex(x0, y0, z0).color(r, g, b, a).next();
        bb.vertex(x1, y1, z1).color(r, g, b, a).next();
        bb.vertex(x2, y2, z2).color(r, g, b, a).next();
        bb.vertex(x2, y2, z2).color(r, g, b, a).next();
    }

    // ==================== 贪心网格合并（面渲染优化） ====================

    /**
     * 贪心网格合并：把矿簇外露的相邻共面四边形合并成大矩形。
     * 6 个方向分别按切片层建立 2D 掩码合并，顶点数相比逐方块面减少 5~10 倍。
     */
    /** 贪心线框：合并共面的外露面，只输出合并矩形的外周 4 条棱（框严格贴合合并矩形边沿，0..1 不延长）。 */
    private static void greedyOutline(BufferBuilder bb, List<ChunkOreData.OrePos> list, OreKind kind,
                                      OreAt lookup, float t, float r, float g, float b) {
        if (list.isEmpty()) return;
        FastSet local = localSet(list);
        for (int dir = 0; dir < 6; dir++) {
            Map<Integer, Map<Integer, Set<Integer>>> planes = new HashMap<>();
            for (ChunkOreData.OrePos p : list) {
                int x = p.x, y = p.y, z = p.z;
                switch (dir) {
                    case 0 -> { if (sameOre(x - 1, y, z, kind, local, lookup)) continue; }
                    case 1 -> { if (sameOre(x + 1, y, z, kind, local, lookup)) continue; }
                    case 2 -> { if (sameOre(x, y - 1, z, kind, local, lookup)) continue; }
                    case 3 -> { if (sameOre(x, y + 1, z, kind, local, lookup)) continue; }
                    case 4 -> { if (sameOre(x, y, z - 1, kind, local, lookup)) continue; }
                    default -> { if (sameOre(x, y, z + 1, kind, local, lookup)) continue; }
                }
                int slice, u, v;
                switch (dir) {
                    case 0 -> { slice = x; u = z; v = y; }
                    case 1 -> { slice = x + 1; u = z; v = y; }
                    case 2 -> { slice = y; u = x; v = z; }
                    case 3 -> { slice = y + 1; u = x; v = z; }
                    case 4 -> { slice = z; u = x; v = y; }
                    default -> { slice = z + 1; u = x; v = y; }
                }
                planes.computeIfAbsent(slice, k -> new TreeMap<>())
                        .computeIfAbsent(v, k -> new HashSet<>()).add(u);
            }
            for (var layer : planes.entrySet()) {
                int slice = layer.getKey();
                Map<Integer, Set<Integer>> grid = layer.getValue();
                while (true) {
                    boolean found = false;
                    for (var it = grid.entrySet().iterator(); it.hasNext(); ) {
                        var en = it.next();
                        if (en.getValue().isEmpty()) { it.remove(); continue; }
                        int u0 = en.getValue().iterator().next();
                        for (int u : en.getValue()) if (u < u0) u0 = u;
                        int w = 0;
                        while (en.getValue().contains(u0 + w)) w++;
                        int h = 1;
                        outer:
                        while (true) {
                            Set<Integer> nextRow = grid.get(en.getKey() + h);
                            if (nextRow == null) break;
                            for (int du = 0; du < w; du++) if (!nextRow.contains(u0 + du)) break outer;
                            h++;
                        }
                        // 画这个合并矩形的 4 条外框棱
                        emitRectFrame(bb, dir, slice, u0, en.getKey(), w, h, t, r, g, b);
                        for (int dv = 0; dv < h; dv++) {
                            Set<Integer> rr = grid.get(en.getKey() + dv);
                            for (int du = 0; du < w; du++) rr.remove(u0 + du);
                        }
                        found = true;
                        break;
                    }
                    if (!found) break;
                }
            }
        }
    }

    private static void emitRectFrame(BufferBuilder bb, int dir, int slice, int u, int v, int w, int h,
                                      float t, float r, float g, float b) {
        float hh = Math.max(0.004f, t * 0.5f);
        switch (dir) {
            case 0 -> {
                float x = slice;
                cube(bb, x - hh, v - hh, u, x + hh, v + hh, u + w, r, g, b, 1f);
                cube(bb, x - hh, v + h - hh, u, x + hh, v + h + hh, u + w, r, g, b, 1f);
                cube(bb, x - hh, v, u - hh, x + hh, v + h, u + hh, r, g, b, 1f);
                cube(bb, x - hh, v, u + w - hh, x + hh, v + h, u + w + hh, r, g, b, 1f);
            }
            case 1 -> {
                float x = slice;
                cube(bb, x - hh, v - hh, u, x + hh, v + hh, u + w, r, g, b, 1f);
                cube(bb, x - hh, v + h - hh, u, x + hh, v + h + hh, u + w, r, g, b, 1f);
                cube(bb, x - hh, v, u - hh, x + hh, v + h, u + hh, r, g, b, 1f);
                cube(bb, x - hh, v, u + w - hh, x + hh, v + h, u + w + hh, r, g, b, 1f);
            }
            case 2, 3 -> {
                float y = slice;
                cube(bb, u - hh, y - hh, v - hh, u + w + hh, y + hh, v + hh, r, g, b, 1f);
                cube(bb, u - hh, y - hh, v + h - hh, u + w + hh, y + hh, v + h + hh, r, g, b, 1f);
                cube(bb, u - hh, y - hh, v, u + hh, y + hh, v + h, r, g, b, 1f);
                cube(bb, u + w - hh, y - hh, v, u + w + hh, y + hh, v + h, r, g, b, 1f);
            }
            case 4, 5 -> {
                float z = slice;
                cube(bb, u - hh, v - hh, z - hh, u + w + hh, v + hh, z + hh, r, g, b, 1f);
                cube(bb, u - hh, v + h - hh, z - hh, u + w + hh, v + h + hh, z + hh, r, g, b, 1f);
                cube(bb, u - hh, v, z - hh, u + hh, v + h, z + hh, r, g, b, 1f);
                cube(bb, u + w - hh, v, z - hh, u + w + hh, v + h, z + hh, r, g, b, 1f);
            }
        }
    }

    private static void drawAxisSegX(BufferBuilder bb, float x, float y, float z0, float z1, float hh,
                                     float r, float g, float b) {
        cube(bb, x - hh, y - hh, z0, x + hh, y + hh, z1, r, g, b, 1f);
    }

    private static void drawAxisSegZ(BufferBuilder bb, float x, float z, float y0, float y1, float hh,
                                     float r, float g, float b) {
        cube(bb, x - hh, y0, z - hh, x + hh, y1, z + hh, r, g, b, 1f);
    }

    private static void greedyFaces(BufferBuilder bb, List<ChunkOreData.OrePos> list, OreKind kind,
                                    OreAt lookup, float r, float g, float b, float a) {
        if (list.isEmpty()) return;

        FastSet local = localSet(list);

        // 预收集本矿种所有出现的外露坐标轴范围（只合并本区块内连续共面的面）
        // 6 个面朝向: 0=-X, 1=+X, 2=-Y, 3=+Y, 4=-Z, 5=+Z
        // 对每个朝向，构建 map: sliceKey -> TreeMap<row(v), Set<col(u)>>（值用 u*100000 编码避免两个集合开销，直接用 Set<Long>）
        for (int dir = 0; dir < 6; dir++) {
            Map<Integer, Map<Integer, Set<Integer>>> planes = new HashMap<>();
            for (ChunkOreData.OrePos p : list) {
                int x = p.x, y = p.y, z = p.z;
                // 若相邻同矿则该面为内面，不加入
                switch (dir) {
                    case 0 -> { if (sameOre(x - 1, y, z, kind, local, lookup)) continue; }
                    case 1 -> { if (sameOre(x + 1, y, z, kind, local, lookup)) continue; }
                    case 2 -> { if (sameOre(x, y - 1, z, kind, local, lookup)) continue; }
                    case 3 -> { if (sameOre(x, y + 1, z, kind, local, lookup)) continue; }
                    case 4 -> { if (sameOre(x, y, z - 1, kind, local, lookup)) continue; }
                    case 5 -> { if (sameOre(x, y, z + 1, kind, local, lookup)) continue; }
                }
                int slice, u, v;
                switch (dir) {
                    case 0 -> { slice = x; u = z; v = y; }
                    case 1 -> { slice = x + 1; u = z; v = y; }
                    case 2 -> { slice = y; u = x; v = z; }
                    case 3 -> { slice = y + 1; u = x; v = z; }
                    case 4 -> { slice = z; u = x; v = y; }
                    default -> { slice = z + 1; u = x; v = y; }
                }
                planes.computeIfAbsent(slice, k -> new TreeMap<>())
                        .computeIfAbsent(v, k -> new HashSet<>()).add(u);
            }
            for (var layerEntry : planes.entrySet()) {
                int slice = layerEntry.getKey();
                Map<Integer, Set<Integer>> grid = layerEntry.getValue();
                for (var rowIt = grid.entrySet().iterator(); rowIt.hasNext(); ) {
                    var e = rowIt.next();
                    if (e.getValue().isEmpty()) { rowIt.remove(); continue; }
                    // 贪心：取当前行最小未处理列 u0，尽量向右延伸 w，再向下延伸 h
                    int u0 = e.getValue().iterator().next();
                    for (int u : e.getValue()) if (u < u0) u0 = u;
                    int w = 0;
                    while (e.getValue().contains(u0 + w)) w++;
                    int h = 1;
                    outer:
                    while (true) {
                        Set<Integer> nextRow = grid.get(e.getKey() + h);
                        if (nextRow == null) break;
                        for (int du = 0; du < w; du++) {
                            if (!nextRow.contains(u0 + du)) break outer;
                        }
                        h++;
                    }
                    // 输出合并后的大矩形面，然后从网格清除对应格子
                    emitQuadForDir(bb, dir, slice, u0, e.getKey(), w, h, r, g, b, a);
                    for (int dv = 0; dv < h; dv++) {
                        Set<Integer> rr = grid.get(e.getKey() + dv);
                        for (int du = 0; du < w; du++) rr.remove(u0 + du);
                    }
                    break; // 外层 forEach 改为 while 重扫（行集合变化，break 重进迭代器）
                }
                // 行内可能还有剩余 u0 后续段，循环重扫直到本层清空
                while (true) {
                    boolean found = false;
                    for (var it = grid.entrySet().iterator(); it.hasNext(); ) {
                        var en = it.next();
                        if (en.getValue().isEmpty()) { it.remove(); continue; }
                        int u0 = en.getValue().iterator().next();
                        for (int u : en.getValue()) if (u < u0) u0 = u;
                        int w = 0;
                        while (en.getValue().contains(u0 + w)) w++;
                        int h = 1;
                        outer:
                        while (true) {
                            Set<Integer> nextRow = grid.get(en.getKey() + h);
                            if (nextRow == null) break;
                            for (int du = 0; du < w; du++) if (!nextRow.contains(u0 + du)) break outer;
                            h++;
                        }
                        emitQuadForDir(bb, dir, slice, u0, en.getKey(), w, h, r, g, b, a);
                        for (int dv = 0; dv < h; dv++) {
                            Set<Integer> rr = grid.get(en.getKey() + dv);
                            for (int du = 0; du < w; du++) rr.remove(u0 + du);
                        }
                        found = true;
                        break;
                    }
                    if (!found) break;
                }
            }
        }
    }

    private static void emitQuadForDir(BufferBuilder bb, int dir, int slice, int u, int v, int w, int h,
                                       float r, float g, float b, float a) {
        switch (dir) {
            case 0 -> quad(bb, slice, v, u, slice, v, u + w, slice, v + h, u + w, slice, v + h, u, r, g, b, a);
            case 1 -> quad(bb, slice, v, u + w, slice, v, u, slice, v + h, u, slice, v + h, u + w, r, g, b, a);
            case 2 -> quad(bb, u, slice, v, u + w, slice, v, u + w, slice, v + h, u, slice, v + h, r, g, b, a);
            case 3 -> quad(bb, u, slice, v + h, u + w, slice, v + h, u + w, slice, v, u, slice, v, r, g, b, a);
            case 4 -> quad(bb, u + w, v, slice, u, v, slice, u, v + h, slice, u + w, v + h, slice, r, g, b, a);
            default -> quad(bb, u, v, slice, u + w, v, slice, u + w, v + h, slice, u, v + h, slice, r, g, b, a);
        }
    }

    // ==================== 线框 ====================

    private static void cube(BufferBuilder bb, float x0, float y0, float z0,
                             float x1, float y1, float z1, float r, float g, float b, float a) {
        quad(bb, x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0, r, g, b, a);
        quad(bb, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, r, g, b, a);
        quad(bb, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, r, g, b, a);
        quad(bb, x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1, r, g, b, a);
        quad(bb, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, r, g, b, a);
        quad(bb, x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0, r, g, b, a);
    }

    private static void quad(BufferBuilder bb, float x0, float y0, float z0,
                             float x1, float y1, float z1, float x2, float y2, float z2,
                             float x3, float y3, float z3, float r, float g, float b, float a) {
        bb.vertex(x0, y0, z0).color(r, g, b, a).next();
        bb.vertex(x1, y1, z1).color(r, g, b, a).next();
        bb.vertex(x2, y2, z2).color(r, g, b, a).next();
        bb.vertex(x3, y3, z3).color(r, g, b, a).next();
    }

    private static void drawPreciseEdges(BufferBuilder bb, int x, int y, int z,
                                         float t, float r, float g, float b) {
        float h = Math.max(0.005f, t * 0.5f);
        for (int i = 0; i < 4; i++) {
            float ey = (i & 1) == 0 ? y : y + 1;
            float ez = (i & 2) == 0 ? z : z + 1;
            cube(bb, x - h, ey - h, ez - h, x + 1 + h, ey + h, ez + h, r, g, b, 1f);
        }
        for (int i = 0; i < 4; i++) {
            float ex = (i & 1) == 0 ? x : x + 1;
            float ez = (i & 2) == 0 ? z : z + 1;
            cube(bb, ex - h, y - h, ez - h, ex + h, y + 1 + h, ez + h, r, g, b, 1f);
        }
        for (int i = 0; i < 4; i++) {
            float ex = (i & 1) == 0 ? x : x + 1;
            float ey = (i & 2) == 0 ? y : y + 1;
            cube(bb, ex - h, ey - h, z - h, ex + h, ey + h, z + 1 + h, r, g, b, 1f);
        }
    }

    private static void drawClusterEdges(BufferBuilder bb, int x, int y, int z, float t,
                                         float r, float g, float b, OreKind kind,
                                         FastSet local, OreAt lookup) {
        float h = Math.max(0.005f, t * 0.5f);
        if (!sameOre(x, y, z - 1, kind, local, lookup)) drawFaceFrame(bb, x, y, z, 2, h, r, g, b);
        if (!sameOre(x, y, z + 1, kind, local, lookup)) drawFaceFrame(bb, x, y, z, 3, h, r, g, b);
        if (!sameOre(x - 1, y, z, kind, local, lookup)) drawFaceFrame(bb, x, y, z, 0, h, r, g, b);
        if (!sameOre(x + 1, y, z, kind, local, lookup)) drawFaceFrame(bb, x, y, z, 1, h, r, g, b);
        if (!sameOre(x, y - 1, z, kind, local, lookup)) drawFaceFrame(bb, x, y, z, 4, h, r, g, b);
        if (!sameOre(x, y + 1, z, kind, local, lookup)) drawFaceFrame(bb, x, y, z, 5, h, r, g, b);
    }

    private static void drawFaceFrame(BufferBuilder bb, int x, int y, int z, int axis, float h,
                                      float r, float g, float b) {
        switch (axis) {
            case 0 -> {
                cube(bb, x - h, y, z - h, x + h, y + 1, z + h, r, g, b, 1f);
                cube(bb, x - h, y, z + 1 - h, x + h, y + 1, z + 1 + h, r, g, b, 1f);
                cube(bb, x - h, y - h, z, x + h, y + h, z + 1, r, g, b, 1f);
                cube(bb, x - h, y + 1 - h, z, x + h, y + 1 + h, z + 1, r, g, b, 1f);
            }
            case 1 -> {
                float X = x + 1;
                cube(bb, X - h, y, z - h, X + h, y + 1, z + h, r, g, b, 1f);
                cube(bb, X - h, y, z + 1 - h, X + h, y + 1, z + 1 + h, r, g, b, 1f);
                cube(bb, X - h, y - h, z, X + h, y + h, z + 1, r, g, b, 1f);
                cube(bb, X - h, y + 1 - h, z, X + h, y + 1 + h, z + 1, r, g, b, 1f);
            }
            case 2 -> {
                cube(bb, x - h, y, z - h, x + h, y + 1, z + h, r, g, b, 1f);
                cube(bb, x + 1 - h, y, z - h, x + 1 + h, y + 1, z + h, r, g, b, 1f);
                cube(bb, x, y - h, z - h, x + 1, y + h, z + h, r, g, b, 1f);
                cube(bb, x, y + 1 - h, z - h, x + 1, y + 1 + h, z + h, r, g, b, 1f);
            }
            case 3 -> {
                float Z = z + 1;
                cube(bb, x - h, y, Z - h, x + h, y + 1, Z + h, r, g, b, 1f);
                cube(bb, x + 1 - h, y, Z - h, x + 1 + h, y + 1, Z + h, r, g, b, 1f);
                cube(bb, x, y - h, Z - h, x + 1, y + h, Z + h, r, g, b, 1f);
                cube(bb, x, y + 1 - h, Z - h, x + 1, y + 1 + h, Z + h, r, g, b, 1f);
            }
            case 4 -> {
                cube(bb, x, y - h, z - h, x + 1, y + h, z + h, r, g, b, 1f);
                cube(bb, x, y - h, z + 1 - h, x + 1, y + h, z + 1 + h, r, g, b, 1f);
                cube(bb, x - h, y - h, z, x + h, y + h, z + 1, r, g, b, 1f);
                cube(bb, x + 1 - h, y - h, z, x + 1 + h, y + h, z + 1, r, g, b, 1f);
            }
            default -> {
                float Y = y + 1;
                cube(bb, x, Y - h, z - h, x + 1, Y + h, z + h, r, g, b, 1f);
                cube(bb, x, Y - h, z + 1 - h, x + 1, Y + h, z + 1 + h, r, g, b, 1f);
                cube(bb, x - h, Y - h, z, x + h, Y + h, z + 1, r, g, b, 1f);
                cube(bb, x + 1 - h, Y - h, z, x + 1 + h, Y + h, z + 1, r, g, b, 1f);
            }
        }
    }

    private static void drawVeinBoxes(BufferBuilder bb, List<ChunkOreData.OrePos> list, float t,
                                      float r, float g, float b) {
        if (list == null || list.isEmpty()) return;
        int n = list.size();
        boolean[] vis = new boolean[n];
        HashMap<Long, Integer> idx = new HashMap<>(n * 2);
        for (int i = 0; i < n; i++) {
            ChunkOreData.OrePos p = list.get(i);
            idx.put(posKey(p.x, p.y, p.z), i);
        }
        int[] queue = new int[n];
        for (int i = 0; i < n; i++) {
            if (vis[i]) continue;
            vis[i] = true;
            int head = 0, tail = 0;
            queue[tail++] = i;
            int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
            int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
            while (head < tail) {
                ChunkOreData.OrePos p = list.get(queue[head++]);
                minX = Math.min(minX, p.x); maxX = Math.max(maxX, p.x);
                minY = Math.min(minY, p.y); maxY = Math.max(maxY, p.y);
                minZ = Math.min(minZ, p.z); maxZ = Math.max(maxZ, p.z);
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dy = -1; dy <= 1; dy++) {
                        for (int dz = -1; dz <= 1; dz++) {
                            if (dx == 0 && dy == 0 && dz == 0) continue;
                            Integer ni = idx.get(posKey(p.x + dx, p.y + dy, p.z + dz));
                            if (ni != null && !vis[ni]) {
                                vis[ni] = true;
                                queue[tail++] = ni;
                            }
                        }
                    }
                }
            }
            drawBoxEdges(bb, minX, minY, minZ, maxX + 1, maxY + 1, maxZ + 1, t, r, g, b);
        }
    }

    private static void drawBoxEdges(BufferBuilder bb, float bx0, float by0, float bz0,
                                     float bx1, float by1, float bz1, float t,
                                     float r, float g, float b) {
        float h = Math.max(0.005f, t * 0.5f);
        cube(bb, bx0 - h, by0, bz0 - h, bx0 + h, by1, bz0 + h, r, g, b, 1f);
        cube(bb, bx1 - h, by0, bz0 - h, bx1 + h, by1, bz0 + h, r, g, b, 1f);
        cube(bb, bx0 - h, by0, bz1 - h, bx0 + h, by1, bz1 + h, r, g, b, 1f);
        cube(bb, bx1 - h, by0, bz1 - h, bx1 + h, by1, bz1 + h, r, g, b, 1f);
        cube(bb, bx0 - h, by1 - h, bz0 - h, bx1 + h, by1 + h, bz0 + h, r, g, b, 1f);
        cube(bb, bx0 - h, by1 - h, bz1 - h, bx1 + h, by1 + h, bz1 + h, r, g, b, 1f);
        cube(bb, bx0 - h, by1 - h, bz0 - h, bx0 + h, by1 + h, bz1 + h, r, g, b, 1f);
        cube(bb, bx1 - h, by1 - h, bz0 - h, bx1 + h, by1 + h, bz1 + h, r, g, b, 1f);
        cube(bb, bx0 - h, by0 - h, bz0 - h, bx1 + h, by0 + h, bz0 + h, r, g, b, 1f);
        cube(bb, bx0 - h, by0 - h, bz1 - h, bx1 + h, by0 + h, bz1 + h, r, g, b, 1f);
        cube(bb, bx0 - h, by0 - h, bz0 - h, bx0 + h, by0 + h, bz1 + h, r, g, b, 1f);
        cube(bb, bx1 - h, by0 - h, bz0 - h, bx1 + h, by0 + h, bz1 + h, r, g, b, 1f);
    }

    private static void collectClusterMarks(List<ChunkOreData.OrePos> list, OreKind kind, List<ClusterMark> out) {
        int n = list.size();
        if (n == 0) return;
        boolean[] vis = new boolean[n];
        HashMap<Long, Integer> idx = new HashMap<>(n * 2);
        for (int i = 0; i < n; i++) {
            ChunkOreData.OrePos p = list.get(i);
            idx.put(posKey(p.x, p.y, p.z), i);
        }
        int[] queue = new int[n];
        for (int i = 0; i < n; i++) {
            if (vis[i]) continue;
            vis[i] = true;
            int head = 0, tail = 0;
            queue[tail++] = i;
            long sx = 0, sy = 0, sz = 0;
            while (head < tail) {
                ChunkOreData.OrePos p = list.get(queue[head++]);
                sx += p.x; sy += p.y; sz += p.z;
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dy = -1; dy <= 1; dy++) {
                        for (int dz = -1; dz <= 1; dz++) {
                            if (dx == 0 && dy == 0 && dz == 0) continue;
                            Integer ni = idx.get(posKey(p.x + dx, p.y + dy, p.z + dz));
                            if (ni != null && !vis[ni]) {
                                vis[ni] = true;
                                queue[tail++] = ni;
                            }
                        }
                    }
                }
            }
            int cx = (int) Math.round((double) sx / tail);
            int cy = (int) Math.round((double) sy / tail);
            int cz = (int) Math.round((double) sz / tail);
            out.add(new ClusterMark(cx, cy, cz, tail, kind));
        }
    }
}
