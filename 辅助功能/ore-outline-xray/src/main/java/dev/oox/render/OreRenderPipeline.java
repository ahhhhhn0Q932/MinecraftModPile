package dev.oox.render;

import dev.oox.data.ChunkOreData;
import dev.oox.data.OreKind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.gl.VertexBuffer;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;

/**
 * 渲染管线：把每个区块的矿点按模式生成网格上传到 VBO（不碰 Sodium）。
 * 模式组合：
 * - 样式 style：PER_BLOCK 逐方块 / CLUSTER 矿簇贴合描边 / VEIN_BOX 矿簇外接框 / POINT 矿簇中心点
 * - 呈现 renderMode：BORDER 边框线框 / FACE 面渲染（仅矿簇外露面，提亮高透明，内面不画）
 */
public final class OreRenderPipeline {

    private static final float INNER = 0.015f;

    private OreRenderPipeline() {}

    @FunctionalInterface
    public interface OreAt {
        OreKind get(int x, int y, int z);
    }

    /** 矿簇标记（点模式用）：中心方块坐标、矿簇数量与矿种。 */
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
        public int version = -1;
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
            if (target.fill != null) { target.fill.close(); target.fill = null; }
            if (target.lines != null) { target.lines.close(); target.lines = null; }
            if (marksOut != null) marksOut.clear();
            return;
        }

        boolean veinBox = "VEIN_BOX".equals(style);
        boolean perBlock = "PER_BLOCK".equals(style);
        boolean faceMode = "FACE".equals(renderMode) && !"POINT".equals(style);
        boolean pointMode = "POINT".equals(style);

        // 注意：Tessellator.getBuffer() 是共享实例，同时 begin 两个会报 Already building!。
        // 因此为填充和描边分别使用独立的 BufferBuilder。
        BufferBuilder fillBb = new BufferBuilder(512 * 1024);
        fillBb.begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR);
        boolean hasFill = false;

        BufferBuilder lineBb = new BufferBuilder(512 * 1024);
        lineBb.begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR);

        if (pointMode) {
            for (Map.Entry<OreKind, List<ChunkOreData.OrePos>> e : data.byKind.entrySet()) {
                buildClusterPoints(fillBb, lineBb, e.getValue(), e.getKey(), fillAlpha, marksOut);
                hasFill = fillAlpha > 0.001f || hasFill;
            }
        } else if (faceMode) {
            // 面渲染：仅画矿簇外露面（6 邻域同矿则该面不画），提亮 + 高不透明度
            for (Map.Entry<OreKind, List<ChunkOreData.OrePos>> e : data.byKind.entrySet()) {
                OreKind kind = e.getKey();
                Set<Long> local = localSet(e.getValue());
                float[] col = unpack(kind.rgb);
                float fr = col[0] * 0.4f + 0.6f;
                float fg = col[1] * 0.4f + 0.6f;
                float fb = col[2] * 0.4f + 0.6f;
                float fa = Math.max(fillAlpha, 0.55f);
                for (ChunkOreData.OrePos ore : e.getValue()) {
                    drawExposedFaces(fillBb, ore.x, ore.y, ore.z, kind, local, lookup, fr, fg, fb, fa);
                    hasFill = true;
                }
            }
        } else {
            // 边框渲染：是否加半透明填充取决于 fillAlpha
            if (!veinBox && fillAlpha > 0.001f) {
                for (Map.Entry<OreKind, List<ChunkOreData.OrePos>> e : data.byKind.entrySet()) {
                    float[] col = unpack(e.getKey().rgb);
                    for (ChunkOreData.OrePos ore : e.getValue()) {
                        cube(fillBb, ore.x + INNER, ore.y + INNER, ore.z + INNER,
                                ore.x + 1 - INNER, ore.y + 1 - INNER, ore.z + 1 - INNER,
                                col[0], col[1], col[2], fillAlpha);
                        hasFill = true;
                    }
                }
            }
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
                for (Map.Entry<OreKind, List<ChunkOreData.OrePos>> e : data.byKind.entrySet()) {
                    OreKind kind = e.getKey();
                    Set<Long> local = localSet(e.getValue());
                    float[] col = unpack(kind.rgb);
                    for (ChunkOreData.OrePos ore : e.getValue()) {
                        drawClusterEdges(lineBb, ore.x, ore.y, ore.z, lineThickness, col[0], col[1], col[2],
                                kind, local, lookup);
                    }
                }
            }
        }

        BufferBuilder.BuiltBuffer fillBuilt = fillBb.endNullable();
        if (fillBuilt != null) {
            if (hasFill) {
                if (target.fill == null) target.fill = new VertexBuffer(VertexBuffer.Usage.STATIC);
                target.fill.bind();
                target.fill.upload(fillBuilt);
                VertexBuffer.unbind();
            } else {
                fillBuilt.release();
            }
        }
        if (!hasFill && target.fill != null) { target.fill.close(); target.fill = null; }

        BufferBuilder.BuiltBuffer lineBuilt = lineBb.endNullable();
        if (lineBuilt != null) {
            if (!lineBuilt.isEmpty()) {
                if (target.lines == null) target.lines = new VertexBuffer(VertexBuffer.Usage.STATIC);
                target.lines.bind();
                target.lines.upload(lineBuilt);
                VertexBuffer.unbind();
            } else {
                lineBuilt.release();
            }
        }
        if (lineBuilt == null || lineBuilt.isEmpty()) {
            if (target.lines != null) { target.lines.close(); target.lines = null; }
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

    private static Set<Long> localSet(List<ChunkOreData.OrePos> list) {
        HashSet<Long> s = new HashSet<>(Math.max(16, list.size() * 2));
        for (ChunkOreData.OrePos p : list) s.add(posKey(p.x, p.y, p.z));
        return s;
    }

    private static boolean sameOre(int x, int y, int z, OreKind kind, Set<Long> local, OreAt lookup) {
        if (local.contains(posKey(x, y, z))) return true;
        if (lookup != null) {
            try {
                return kind == lookup.get(x, y, z);
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    /** 立方体 6 面（25 顶点：0..24）。 */
    private static void cube(BufferBuilder bb, float x0, float y0, float z0,
                             float x1, float y1, float z1, float r, float g, float b, float a) {
        quad(bb, x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0, r, g, b, a); // -z
        quad(bb, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, r, g, b, a); // +z
        quad(bb, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, r, g, b, a); // -x
        quad(bb, x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1, r, g, b, a); // +x
        quad(bb, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, r, g, b, a); // -y
        quad(bb, x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0, r, g, b, a); // +y
    }

    private static void quad(BufferBuilder bb, float x0, float y0, float z0,
                             float x1, float y1, float z1, float x2, float y2, float z2,
                             float x3, float y3, float z3, float r, float g, float b, float a) {
        bb.vertex(x0, y0, z0).color(r, g, b, a).next();
        bb.vertex(x1, y1, z1).color(r, g, b, a).next();
        bb.vertex(x2, y2, z2).color(r, g, b, a).next();
        bb.vertex(x3, y3, z3).color(r, g, b, a).next();
    }

    /** 外露面（6 面按需绘制，用于 FACE 模式）。 */
    private static void drawExposedFaces(BufferBuilder bb, int x, int y, int z,
                                         OreKind kind, Set<Long> local, OreAt lookup,
                                         float r, float g, float b, float a) {
        float x0 = x + INNER, x1 = x + 1 - INNER;
        float y0 = y + INNER, y1 = y + 1 - INNER;
        float z0 = z + INNER, z1 = z + 1 - INNER;
        if (!sameOre(x, y, z - 1, kind, local, lookup)) quad(bb, x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0, r, g, b, a);
        if (!sameOre(x, y, z + 1, kind, local, lookup)) quad(bb, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, r, g, b, a);
        if (!sameOre(x - 1, y, z, kind, local, lookup)) quad(bb, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, r, g, b, a);
        if (!sameOre(x + 1, y, z, kind, local, lookup)) quad(bb, x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1, r, g, b, a);
        if (!sameOre(x, y - 1, z, kind, local, lookup)) quad(bb, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, r, g, b, a);
        if (!sameOre(x, y + 1, z, kind, local, lookup)) quad(bb, x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0, r, g, b, a);
    }

    /** 精确逐方块 12 条棱（棱柱严格在 0..1 内不延长，端头不交叉）。 */
    private static void drawPreciseEdges(BufferBuilder bb, int x, int y, int z,
                                         float t, float r, float g, float b) {
        float h = t * 0.5f;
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

    /**
     * 矿簇贴合描边（P2 效果）：只画每个矿石「外露面」的四周边框，共享棱只画一次。
     * 严格贴合矿簇阶梯外形，绝不包入周围石头空隙。
     */
    private static void drawClusterEdges(BufferBuilder bb, int x, int y, int z, float t,
                                         float r, float g, float b, OreKind kind,
                                         Set<Long> local, OreAt lookup) {
        float h = t * 0.5f;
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

    /** 矿簇外接框：每个连通块画一个整体外接长方体框。 */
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
        float h = t * 0.5f;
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

    /** 点模式：连通矿簇几何中心取所在方块，在方块中心画小立方体，同时记录标签。 */
    private static void buildClusterPoints(BufferBuilder fillBb, BufferBuilder lineBb,
                                           List<ChunkOreData.OrePos> list, OreKind kind,
                                           float fillAlpha, List<ClusterMark> marksOut) {
        int n = list.size();
        if (n == 0) return;
        boolean[] vis = new boolean[n];
        HashMap<Long, Integer> idx = new HashMap<>(n * 2);
        for (int i = 0; i < n; i++) {
            ChunkOreData.OrePos p = list.get(i);
            idx.put(posKey(p.x, p.y, p.z), i);
        }
        int[] queue = new int[n];
        float[] col = unpack(kind.rgb);
        float pr = col[0] * 0.7f + 0.3f, pg = col[1] * 0.7f + 0.3f, pb = col[2] * 0.7f + 0.3f;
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
            if (marksOut != null) marksOut.add(new ClusterMark(cx, cy, cz, tail, kind));
            float ccx = cx + 0.5f, ccy = cy + 0.5f, ccz = cz + 0.5f;
            float half = 0.36f;
            cube(fillBb, ccx - half, ccy - half, ccz - half, ccx + half, ccy + half, ccz + half,
                    pr, pg, pb, Math.max(fillAlpha, 0.85f));
            drawBoxEdges(lineBb, ccx - half, ccy - half, ccz - half,
                    ccx + half, ccy + half, ccz + half, 0.06f, 1f, 1f, 1f);
        }
    }

    /**
     * 绘制 VBO（view 已含相机旋转 + 平移）。
     */
    public static void draw(ChunkBuffers buf, org.joml.Matrix4f viewMatrix, org.joml.Matrix4f projectionMatrix,
                            boolean drawFill, boolean drawLines) {
        if (buf == null || (!drawFill && !drawLines)) return;
        var program = net.minecraft.client.render.GameRenderer.getPositionColorProgram();
        if (drawFill && buf.fill != null) {
            buf.fill.bind();
            buf.fill.draw(viewMatrix, projectionMatrix, program);
        }
        if (drawLines && buf.lines != null) {
            buf.lines.bind();
            buf.lines.draw(viewMatrix, projectionMatrix, program);
        }
        VertexBuffer.unbind();
    }
}
