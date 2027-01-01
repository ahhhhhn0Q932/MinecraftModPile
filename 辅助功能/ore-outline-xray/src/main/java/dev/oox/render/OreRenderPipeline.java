package dev.oox.render;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.oox.data.ChunkOreData;
import dev.oox.data.OreKind;
import java.util.List;
import java.util.Map;
import net.minecraft.client.gl.ShaderProgram;
import net.minecraft.client.gl.VertexBuffer;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.Box;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

/**
 * 渲染层：把每个区块的矿点生成线框 + 半透明填充网格并上传到 VBO。
 * 只使用原版 position_color 着色器，不接触 Sodium 任何内部类。
 */
public final class OreRenderPipeline {

    /** 内缩量，避免填充面与矿方块表面 z-fighting。 */
    private static final float INNER = 0.015f;

    private OreRenderPipeline() {}

    /** 区块 VBO 缓存：每个区块 2 个 buffer（填充 + 描边），懒创建。 */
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

    /**
     * 构建一个区块的所有矿点几何并上传到 VBO。
     * 必须在渲染线程调用。
     */
    @FunctionalInterface
    public interface OreAt {
        OreKind get(int x, int y, int z);
    }

    /**
     * @param style PER_BLOCK / CLUSTER / VEIN_BOX（兼容旧值 CHUNK_OUTLINE -> CLUSTER）
     * @param lookup 跨区块邻居矿点查询（用于矿簇边缘跨区块去内部线）
     */
    public static void rebuild(ChunkBuffers target, ChunkOreData data,
                               float fillAlpha, float lineThickness, String style,
                               OreAt lookup) {
        if (data == null || data.isEmpty()) {
            if (target.fill != null) { target.fill.close(); target.fill = null; }
            if (target.lines != null) { target.lines.close(); target.lines = null; }
            return;
        }

        Tessellator tess = Tessellator.getInstance();
        BufferBuilder fillBb = tess.getBuffer();
        fillBb.begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR);
        boolean hasFill = false;

        boolean veinBox = "VEIN_BOX".equals(style);
        boolean perBlock = "PER_BLOCK".equals(style) || !veinBox && !"CLUSTER".equals(style) && !"CHUNK_OUTLINE".equals(style);

        if (!veinBox && fillAlpha > 0.001f) {
            for (Map.Entry<OreKind, List<ChunkOreData.OrePos>> e : data.byKind.entrySet()) {
                float r = ((e.getKey().rgb >> 16) & 0xFF) / 255f;
                float g = ((e.getKey().rgb >> 8) & 0xFF) / 255f;
                float b = (e.getKey().rgb & 0xFF) / 255f;
                for (ChunkOreData.OrePos ore : e.getValue()) {
                    float x0 = ore.x + INNER, x1 = ore.x + 1 - INNER;
                    float y0 = ore.y + INNER, y1 = ore.y + 1 - INNER;
                    float z0 = ore.z + INNER, z1 = ore.z + 1 - INNER;
                    cube(fillBb, x0, y0, z0, x1, y1, z1, r, g, b, fillAlpha);
                    hasFill = true;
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

        BufferBuilder lineBb = tess.getBuffer();
        lineBb.begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR);

        if (veinBox) {
            // 矿簇外接框：按连通分量（26 邻域）画整体外接盒，最省顶点
            for (Map.Entry<OreKind, List<ChunkOreData.OrePos>> e : data.byKind.entrySet()) {
                float[] col = unpack(e.getKey().rgb);
                drawVeinBoxes(lineBb, e.getValue(), lineThickness, col[0], col[1], col[2]);
            }
        } else if (perBlock) {
            for (Map.Entry<OreKind, List<ChunkOreData.OrePos>> e : data.byKind.entrySet()) {
                float[] col = unpack(e.getKey().rgb);
                for (ChunkOreData.OrePos ore : e.getValue()) {
                    drawEdges(lineBb, ore.x, ore.y, ore.z, lineThickness, col[0], col[1], col[2]);
                }
            }
        } else {
            // CLUSTER（类发光矿簇描边）：只画矿簇外部边缘，剔除被 4 格同矿包围的内部边
            for (Map.Entry<OreKind, List<ChunkOreData.OrePos>> e : data.byKind.entrySet()) {
                OreKind kind = e.getKey();
                java.util.HashSet<Long> local = new java.util.HashSet<>();
                for (ChunkOreData.OrePos p : e.getValue()) local.add(posKey(p.x, p.y, p.z));
                float[] col = unpack(kind.rgb);
                for (ChunkOreData.OrePos ore : e.getValue()) {
                    drawClusterEdges(lineBb, ore.x, ore.y, ore.z, lineThickness, col[0], col[1], col[2],
                            kind, local, lookup);
                }
            }
        }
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

    /** 写入一个完整的 6 面立方体（每面 4 顶点）。 */
    private static void cube(BufferBuilder bb, float x0, float y0, float z0,
                             float x1, float y1, float z1, float r, float g, float b, float a) {
        // -Z 面
        quad(bb, x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0, r, g, b, a);
        // +Z 面
        quad(bb, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, r, g, b, a);
        // -X 面
        quad(bb, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, r, g, b, a);
        // +X 面
        quad(bb, x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1, r, g, b, a);
        // -Y 面
        quad(bb, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, r, g, b, a);
        // +Y 面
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

    /** 12 条边，每条边用一个细长四棱柱（6 面）绘制，跨平台线宽稳定。 */
    private static void drawEdges(BufferBuilder bb, float x, float y, float z,
                                  float t, float r, float g, float b) {
        float h = t * 0.5f;
        float x0 = x - h, x1 = x + 1f + h;
        float y0 = y - h, y1 = y + 1f + h;
        float z0 = z - h, z1 = z + 1f + h;
        // 4 条竖边（沿 Y）
        for (int i = 0; i < 4; i++) {
            float ex = (i & 1) == 0 ? x0 : x1;
            float ez = (i & 2) == 0 ? z0 : z1;
            cube(bb, ex - h, y0, ez - h, ex + h, y1, ez + h, r, g, b, 1f);
        }
        // 4 条横边（沿 X）
        for (int i = 0; i < 4; i++) {
            float ey = (i & 1) == 0 ? y0 : y1;
            float ez = (i & 2) == 0 ? z0 : z1;
            cube(bb, x0 - h, ey - h, ez - h, x1 + h, ey + h, ez + h, r, g, b, 1f);
        }
        // 4 条横边（沿 Z）
        for (int i = 0; i < 4; i++) {
            float ey = (i & 1) == 0 ? y0 : y1;
            float ex = (i & 2) == 0 ? x0 : x1;
            cube(bb, ex - h, ey - h, z0 - h, ex + h, ey + h, z1 + h, r, g, b, 1f);
        }
    }

    private static long posKey(int x, int y, int z) {
        return (((long) x) & 0x3FFFFFFL) << 38 | (((long) z) & 0x3FFFFFFL) << 12 | ((long) y & 0xFFFL);
    }

    private static boolean sameOre(int x, int y, int z, OreKind kind, java.util.Set<Long> local, OreAt lookup) {
        if (local.contains(posKey(x, y, z))) return true;
        if (lookup != null) {
            try {
                return kind == lookup.get(x, y, z);
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    /** 画矿簇的外露边缘：每条棱对应的 4 个邻接格若全是同种矿，则该棱在矿簇内部，跳过。 */
    private static void drawClusterEdges(BufferBuilder bb, int x, int y, int z, float t,
                                         float r, float g, float b, OreKind kind,
                                         java.util.Set<Long> local, OreAt lookup) {
        float h = t * 0.5f;
        float x0 = x - h, x1 = x + 1f + h;
        float y0 = y - h, y1 = y + 1f + h;
        float z0 = z - h, z1 = z + 1f + h;

        // 4 条平行 Y 的棱：位置 (x + sx, z + sz)，sx/sz ∈ {0,1}
        for (int i = 0; i < 4; i++) {
            int sx = (i & 1) == 0 ? 0 : 1;
            int sz = (i & 2) == 0 ? 0 : 1;
            int X = x + sx, Z = z + sz;
            boolean interior =
                    sameOre(X - 1, y, Z - 1, kind, local, lookup) &&
                    sameOre(X,     y, Z - 1, kind, local, lookup) &&
                    sameOre(X - 1, y, Z,     kind, local, lookup) &&
                    sameOre(X,     y, Z,     kind, local, lookup);
            if (interior) continue;
            float ex = sx == 0 ? x0 : x1;
            float ez = sz == 0 ? z0 : z1;
            cube(bb, ex - h, y0, ez - h, ex + h, y1, ez + h, r, g, b, 1f);
        }
        // 4 条平行 X 的棱：位置 (y + sy, z + sz)
        for (int i = 0; i < 4; i++) {
            int sy = (i & 1) == 0 ? 0 : 1;
            int sz = (i & 2) == 0 ? 0 : 1;
            int Y = y + sy, Z = z + sz;
            boolean interior =
                    sameOre(x, Y - 1, Z - 1, kind, local, lookup) &&
                    sameOre(x, Y,     Z - 1, kind, local, lookup) &&
                    sameOre(x, Y - 1, Z,     kind, local, lookup) &&
                    sameOre(x, Y,     Z,     kind, local, lookup);
            if (interior) continue;
            float ey = sy == 0 ? y0 : y1;
            float ez = sz == 0 ? z0 : z1;
            cube(bb, x0 - h, ey - h, ez - h, x1 + h, ey + h, ez + h, r, g, b, 1f);
        }
        // 4 条平行 Z 的棱：位置 (x + sx, y + sy)
        for (int i = 0; i < 4; i++) {
            int sx = (i & 1) == 0 ? 0 : 1;
            int sy = (i & 2) == 0 ? 0 : 1;
            int X = x + sx, Y = y + sy;
            boolean interior =
                    sameOre(X - 1, Y - 1, z, kind, local, lookup) &&
                    sameOre(X,     Y - 1, z, kind, local, lookup) &&
                    sameOre(X - 1, Y,     z, kind, local, lookup) &&
                    sameOre(X,     Y,     z, kind, local, lookup);
            if (interior) continue;
            float ex = sx == 0 ? x0 : x1;
            float ey = sy == 0 ? y0 : y1;
            cube(bb, ex - h, ey - h, z0 - h, ex + h, ey + h, z1 + h, r, g, b, 1f);
        }
    }

    /** 矿簇外接框：连通块（26 邻域）各画一个大外接长方体框。 */
    private static void drawVeinBoxes(BufferBuilder bb, List<ChunkOreData.OrePos> list, float t,
                                      float r, float g, float b) {
        if (list == null || list.isEmpty()) return;
        int n = list.size();
        boolean[] visited = new boolean[n];
        // 建局部索引加速
        java.util.HashMap<Long, Integer> index = new java.util.HashMap<>(n * 2);
        for (int i = 0; i < n; i++) {
            ChunkOreData.OrePos p = list.get(i);
            index.put(posKey(p.x, p.y, p.z), i);
        }
        int[] queue = new int[n];
        for (int i = 0; i < n; i++) {
            if (visited[i]) continue;
            visited[i] = true;
            int head = 0, tail = 0;
            queue[tail++] = i;
            int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
            int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
            while (head < tail) {
                int cur = queue[head++];
                ChunkOreData.OrePos p = list.get(cur);
                minX = Math.min(minX, p.x); maxX = Math.max(maxX, p.x);
                minY = Math.min(minY, p.y); maxY = Math.max(maxY, p.y);
                minZ = Math.min(minZ, p.z); maxZ = Math.max(maxZ, p.z);
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dy = -1; dy <= 1; dy++) {
                        for (int dz = -1; dz <= 1; dz++) {
                            if (dx == 0 && dy == 0 && dz == 0) continue;
                            Integer ni = index.get(posKey(p.x + dx, p.y + dy, p.z + dz));
                            if (ni != null && !visited[ni]) {
                                visited[ni] = true;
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
        // 4 竖棱
        cube(bb, bx0 - h, by0, bz0 - h, bx0 + h, by1, bz0 + h, r, g, b, 1f);
        cube(bb, bx1 - h, by0, bz0 - h, bx1 + h, by1, bz0 + h, r, g, b, 1f);
        cube(bb, bx0 - h, by0, bz1 - h, bx0 + h, by1, bz1 + h, r, g, b, 1f);
        cube(bb, bx1 - h, by0, bz1 - h, bx1 + h, by1, bz1 + h, r, g, b, 1f);
        // 顶面 4 棱
        cube(bb, bx0 - h, by1 - h, bz0 - h, bx1 + h, by1 + h, bz0 + h, r, g, b, 1f);
        cube(bb, bx0 - h, by1 - h, bz1 - h, bx1 + h, by1 + h, bz1 + h, r, g, b, 1f);
        cube(bb, bx0 - h, by1 - h, bz0 - h, bx0 + h, by1 + h, bz1 + h, r, g, b, 1f);
        cube(bb, bx1 - h, by1 - h, bz0 - h, bx1 + h, by1 + h, bz1 + h, r, g, b, 1f);
        // 底面 4 棱
        cube(bb, bx0 - h, by0 - h, bz0 - h, bx1 + h, by0 + h, bz0 + h, r, g, b, 1f);
        cube(bb, bx0 - h, by0 - h, bz1 - h, bx1 + h, by0 + h, bz1 + h, r, g, b, 1f);
        cube(bb, bx0 - h, by0 - h, bz0 - h, bx0 + h, by0 + h, bz1 + h, r, g, b, 1f);
        cube(bb, bx1 - h, by0 - h, bz0 - h, bx1 + h, by0 + h, bz1 + h, r, g, b, 1f);
    }

    /**
     * 渲染线程绘制：先画填充（无深度写），再画描边（不透明，关深度测试）。
     * viewMatrix 必须已经包含相机平移（即 world -> camera 空间变换）。
     */
    public static void draw(ChunkBuffers buf, Matrix4f viewMatrix, Matrix4f projectionMatrix,
                            boolean drawFill, boolean drawLines) {
        if (buf == null) return;
        if (!drawFill && !drawLines) return;

        ShaderProgram program = net.minecraft.client.render.GameRenderer.getPositionColorProgram();

        RenderSystem.disableDepthTest();
        RenderSystem.disableCull();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.depthMask(false);
        RenderSystem.setShader(net.minecraft.client.render.GameRenderer::getPositionColorProgram);

        if (drawFill && buf.fill != null) {
            buf.fill.bind();
            buf.fill.draw(viewMatrix, projectionMatrix, program);
        }
        RenderSystem.depthMask(true);
        if (drawLines && buf.lines != null) {
            RenderSystem.disableBlend();
            buf.lines.bind();
            buf.lines.draw(viewMatrix, projectionMatrix, program);
            RenderSystem.enableBlend();
        }
        VertexBuffer.unbind();

        RenderSystem.depthMask(true);
        RenderSystem.enableDepthTest();
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }
}
