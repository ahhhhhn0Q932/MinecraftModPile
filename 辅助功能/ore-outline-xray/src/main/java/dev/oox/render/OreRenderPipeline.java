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
    public static void rebuild(ChunkBuffers target, ChunkOreData data,
                               float fillAlpha, float lineThickness, boolean outlineOnly) {
        if (data == null || data.isEmpty()) {
            if (target.fill != null) { target.fill.close(); target.fill = null; }
            if (target.lines != null) { target.lines.close(); target.lines = null; }
            return;
        }

        Tessellator tess = Tessellator.getInstance();
        BufferBuilder fillBb = tess.getBuffer();
        fillBb.begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR);
        boolean hasFill = false;

        if (!outlineOnly) {
            for (Map.Entry<OreKind, List<ChunkOreData.OrePos>> e : data.byKind.entrySet()) {
                float r = ((e.getKey().rgb >> 16) & 0xFF) / 255f;
                float g = ((e.getKey().rgb >> 8) & 0xFF) / 255f;
                float b = (e.getKey().rgb & 0xFF) / 255f;
                float a = fillAlpha;
                for (ChunkOreData.OrePos ore : e.getValue()) {
                    float x0 = ore.x + INNER, x1 = ore.x + 1 - INNER;
                    float y0 = ore.y + INNER, y1 = ore.y + 1 - INNER;
                    float z0 = ore.z + INNER, z1 = ore.z + 1 - INNER;
                    cube(fillBb, x0, y0, z0, x1, y1, z1, r, g, b, a);
                    hasFill = true;
                }
            }
        }
        BufferBuilder.BuiltBuffer fillBuilt = fillBb.endNullable();
        // 注意：VertexBuffer.upload() 内部 finally 已调用 release()，绝不能二次 release。
        if (fillBuilt != null) {
            if (hasFill) {
                if (target.fill == null) target.fill = new VertexBuffer(VertexBuffer.Usage.STATIC);
                target.fill.upload(fillBuilt);
            } else {
                fillBuilt.release();
            }
        }
        if (!hasFill && target.fill != null) { target.fill.close(); target.fill = null; }

        BufferBuilder lineBb = tess.getBuffer();
        lineBb.begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR);
        for (Map.Entry<OreKind, List<ChunkOreData.OrePos>> e : data.byKind.entrySet()) {
            float[] col = unpack(e.getKey().rgb);
            // 描边固定不透明（受全局颜色调制影响）
            float r = col[0], g = col[1], b = col[2];
            for (ChunkOreData.OrePos ore : e.getValue()) {
                drawEdges(lineBb, ore.x, ore.y, ore.z, lineThickness, r, g, b);
            }
        }
        BufferBuilder.BuiltBuffer lineBuilt = lineBb.endNullable();
        if (lineBuilt != null) {
            if (!lineBuilt.isEmpty()) {
                if (target.lines == null) target.lines = new VertexBuffer(VertexBuffer.Usage.STATIC);
                target.lines.upload(lineBuilt);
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
