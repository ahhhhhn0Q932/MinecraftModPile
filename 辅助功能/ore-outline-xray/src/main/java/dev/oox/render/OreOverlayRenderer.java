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
    }

    private final Map<Long, Entry> entries = new HashMap<>();
    private long frame;
    private int lastBufferCount;

    public int bufferCount() { return lastBufferCount; }

    public void clear() {
        for (Entry e : entries.values()) e.buffers.close();
        entries.clear();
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
                       int showRadius, float fillAlpha, float lineThickness, boolean outlineOnly,
                       int minY, int maxY, boolean[] enabledKinds) {
        if (ctx.world() == null || ctx.camera() == null) return;
        frame++;

        var cameraPos = ctx.camera().getPos();
        float camX = (float) cameraPos.x;
        float camY = (float) cameraPos.y;
        float camZ = (float) cameraPos.z;

        // 视图矩阵：此时 matrixStack 已包含相机旋转，但不含相机平移（原版通过 chunkOffset uniform 处理）。
        // 这里构造 R * T(-cameraPos)，让 VBO 内保存的“世界坐标”顶点正确落在相机空间。
        Matrix4f view = new Matrix4f(ctx.matrixStack().peek().getPositionMatrix());
        view.translate(-camX, -camY, -camZ);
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
                long wantVersion = (((long) versionKey) << 32) ^ data.totalCount() ^ ((long) data.hashCode() << 16);
                if (entry.dataVersion != wantVersion) {
                    OreRenderPipeline.rebuild(entry.buffers, data, fillAlpha, lineThickness, outlineOnly);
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
        float[] prevColor = RenderSystem.getShaderColor();
        RenderSystem.setShader(GameRenderer::getPositionColorProgram);
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        RenderSystem.disableDepthTest();
        RenderSystem.disableCull();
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
        for (Entry e : toDraw) {
            if (e.buffers.lines != null) {
                e.buffers.lines.bind();
                e.buffers.lines.draw(view, projection, GameRenderer.getPositionColorProgram());
            }
        }
        VertexBuffer.unbind();

        // 4) 恢复状态
        RenderSystem.depthMask(true);
        RenderSystem.enableDepthTest();
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
        RenderSystem.setShaderColor(prevColor[0], prevColor[1], prevColor[2], prevColor[3]);
        lastBufferCount = entries.size();
    }
}
