package dev.oox.render;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.oox.data.ChunkOreData;
import dev.oox.data.OreKind;
import dev.oox.data.TombstoneTracker;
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
 * 世界渲染叠加层：在 WorldRenderEvents.LAST 阶段把各区块的矿石描边/填充 VBO 画出来。
 *
 * 数据来源由外部解析器决定（传统扫描 / 种子预测 / 混合）。
 * 这里只负责：区块 -> 缓冲区的缓存、按数据版本重建、视锥剔除、绘制与状态恢复。
 * 所有绘制使用 position_color 着色器 + 相机相对坐标（即 view 矩阵含 -cameraPos 平移），
 * 不依赖 Sodium 任何内部实现。
 */
public final class OreOverlayRenderer {

    /** 数据解析器：返回某区块当前应显示的矿石数据（可能为 null）。 */
    @FunctionalInterface
    public interface DataResolver {
        ChunkOreData resolve(long chunkPos, int chunkX, int chunkZ);
    }

    private static final class Entry {
        final OreRenderPipeline.ChunkBuffers buffers = new OreRenderPipeline.ChunkBuffers();
        long dataVersion = Long.MIN_VALUE;
        int oreCount = -1;
        long lastSeenFrame = -1;
        final java.util.List<OreRenderPipeline.ClusterMark> marks = new java.util.ArrayList<>();
    }

    private final Map<Long, Entry> entries = new HashMap<>();
    /** 点模式本帧待画的 2D 屏幕标签（x, y 为缩放后屏幕像素，label 文本，rgb 强调色） */
    public static final class ScreenLabel {
        public final float x, y;
        public final String text;
        public final int accentRgb;
        public ScreenLabel(float x, float y, String text, int accentRgb) {
            this.x = x; this.y = y; this.text = text; this.accentRgb = accentRgb;
        }
    }
    private final List<ScreenLabel> screenLabels = new java.util.ArrayList<>();
    public List<ScreenLabel> screenLabels() { return screenLabels; }
    private long frame;
    private int lastBufferCount;

    public int bufferCount() { return lastBufferCount; }

    public void clear() {
        for (Entry e : entries.values()) e.buffers.close();
        entries.clear();
        screenLabels.clear();
        lastBufferCount = 0;
    }

    /**
     * 在 LAST 事件中调用。
     *
     * @param enabledKinds 当前启用的矿种
     * @param resolver     数据解析器
     * @param versionKey   当前数据版本（任何数据源变化时递增，用于触发重建）
     * @param showRadius   显示半径（区块）
     * @param fillAlpha    填充透明度
     * @param lineThickness 描边粗细
     * @param outlineOnly  是否只画描边
     */
    public void render(WorldRenderContext ctx, DataResolver resolver, int versionKey,
                       int showRadius, float fillAlpha, float lineThickness, String style, String renderMode,
                       int pointLabelDistance,
                       int minY, int maxY, boolean[] enabledKinds) {
        if (ctx.world() == null || ctx.camera() == null) return;
        frame++;

        var cameraPos = ctx.camera().getPos();
        float camX = (float) cameraPos.x;
        float camY = (float) cameraPos.y;
        float camZ = (float) cameraPos.z;

        // 视图矩阵：LAST 事件里 ctx.matrixStack() 已被 pop 回单位矩阵（原版靠 chunkOffset 处理相机平移），
        // 因此这里直接用相机 pitch/yaw 构造旋转，再右乘相机平移，得到严格的 R * T(-cameraPos)。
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

        // 1) 收集需要显示/重建的区块
        List<Entry> toDraw = new ArrayList<>();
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
                // 把线宽/样式/透明度编码进版本号，改动滑条后立即重建（不用等数据变）
                long styleHash = (style.hashCode() * 31L) ^ (renderMode.hashCode() * 7L) ^ Math.round(lineThickness * 10000f) ^ (Math.round(fillAlpha * 1000f) << 24);
                long wantVersion = (((long) versionKey) << 32) ^ (data.totalCount() + data.hashCode() * 7L) ^ (styleHash * 31L);
                if (entry.dataVersion != wantVersion) {
                    OreRenderPipeline.OreAt neighbor = (x, y, z) -> findOreAt(data, resolver, x, y, z);
                    entry.marks.clear();
                    OreRenderPipeline.rebuild(entry.buffers, data, fillAlpha, lineThickness, style, renderMode, neighbor, entry.marks);
                    entry.dataVersion = wantVersion;
                    entry.oreCount = data.totalCount();
                }
                if (frustum != null) {
                    Box box = new Box(cx << 4, Math.max(minY, -64), cz << 4,
                            (cx << 4) + 16, Math.min(maxY, 320) + 1, (cz << 4) + 16);
                    if (!frustum.isVisible(box)) continue;
                }
                toDraw.add(entry);
            }
        }

        // 2) 清理长时间没出现的缓冲区（防止远离后显存泄漏）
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

        // 3) 绘制：关闭深度测试实现隔墙可见，先填充后描边
        boolean faceMode = "FACE".equals(renderMode);
        boolean pointMode = "POINT".equals(style);
        float[] prevColor = RenderSystem.getShaderColor();
        RenderSystem.setShader(GameRenderer::getPositionColorProgram);
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        RenderSystem.disableDepthTest();
        RenderSystem.enableCull(); // 只画朝向我们的面，去掉背面重叠造成的模糊
        if (!faceMode && !pointMode) RenderSystem.disableCull();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.depthMask(false);

        if (fillAlpha > 0.001f || faceMode || pointMode) {
            for (Entry e : toDraw) {
                if (e.buffers.fill != null) {
                    e.buffers.fill.bind();
                    e.buffers.fill.draw(view, projection, GameRenderer.getPositionColorProgram());
                }
            }
        }
        RenderSystem.depthMask(true);
        RenderSystem.disableBlend();
        for (Entry e : toDraw) {
            if (e.buffers.lines != null) {
                e.buffers.lines.bind();
                e.buffers.lines.draw(view, projection, GameRenderer.getPositionColorProgram());
            }
        }
        VertexBuffer.unbind();

        // 点模式：把距离内的矿簇标签投影成 2D 屏幕坐标，交给 HudRenderCallback 用 2D 文字画（类 Xaero 标点名字）
        screenLabels.clear();
        if (pointMode && pointLabelDistance > 0) {
            projectPointLabels(toDraw, projection, view, pointLabelDistance);
        }

        // 4) 恢复状态
        RenderSystem.depthMask(true);
        RenderSystem.enableDepthTest();
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
        RenderSystem.setShaderColor(prevColor[0], prevColor[1], prevColor[2], prevColor[3]);
        lastBufferCount = entries.size();
        if (!loggedFirstDraw && !toDraw.isEmpty()) {
            loggedFirstDraw = true;
            org.slf4j.LoggerFactory.getLogger("OOX-Render").info(
                "[OOX] 开始绘制: 可见区块 {} 个, camPos=({}, {}, {}), view0=({}, {}, {}, {})",
                toDraw.size(), cameraPos.x, cameraPos.y, cameraPos.z,
                view.m00(), view.m10(), view.m20(), view.m30());
        }
    }
    private void projectPointLabels(List<Entry> entries, Matrix4f projection, Matrix4f view, int maxDist) {
        net.minecraft.client.MinecraftClient mc = net.minecraft.client.MinecraftClient.getInstance();
        double camX = mc.gameRenderer.getCamera().getPos().x;
        double camY = mc.gameRenderer.getCamera().getPos().y;
        double camZ = mc.gameRenderer.getCamera().getPos().z;
        double maxD2 = (double) maxDist * maxDist;
        int sw = mc.getWindow().getScaledWidth();
        int sh = mc.getWindow().getScaledHeight();
        org.joml.Matrix4f pv = new Matrix4f(projection).mul(view);
        org.joml.Vector4f v = new org.joml.Vector4f();

        for (Entry e : entries) {
            for (OreRenderPipeline.ClusterMark m : e.marks) {
                double dx = (m.x + 0.5) - camX;
                double dy = (m.y + 0.5) - camY;
                double dz = (m.z + 0.5) - camZ;
                if (dx * dx + dy * dy + dz * dz > maxD2) continue; // 远处只留点，不显示数字

                // 在点的正上方 1.0 格位置投影（点在 0.5 格中心，标签高一点）
                v.set((float) dx, (float) dy + 1.1f, (float) dz, 1.0f);
                v.mul(pv);
                if (v.w <= 0.001f) continue; // 在相机背后
                float nx = v.x / v.w, ny = v.y / v.w;
                if (nx < -1.1f || nx > 1.1f || ny < -1.1f || ny > 1.1f) continue; // 屏幕外
                float sx = (nx * 0.5f + 0.5f) * sw;
                float sy = (-ny * 0.5f + 0.5f) * sh;
                screenLabels.add(new ScreenLabel(sx, sy, String.valueOf(m.count), m.kind.rgb));
            }
        }
    }

    private static boolean loggedFirstDraw = false;

    /** 跨区块查询某格是否为矿：先查本区块快照，再查相邻区块解析结果。 */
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
        for (java.util.List<ChunkOreData.OrePos> list : d.byKind.values()) {
            for (ChunkOreData.OrePos p : list) {
                if (p.x == x && p.y == y && p.z == z) return p.kind;
            }
        }
        return null;
    }
}
