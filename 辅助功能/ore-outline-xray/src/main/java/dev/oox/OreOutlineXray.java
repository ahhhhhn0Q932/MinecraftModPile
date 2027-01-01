package dev.oox;

import dev.oox.command.OoxCommands;
import dev.oox.config.OoxConfig;
import dev.oox.data.ChunkOreData;
import dev.oox.data.OreKind;
import dev.oox.data.TombstoneTracker;
import dev.oox.data.WorldDataStore;
import dev.oox.keybind.OoxKeybinds;
import dev.oox.render.OreOverlayRenderer;
import dev.oox.scan.ScanCoordinator;
import dev.oox.seed.PredictionCoordinator;
import dev.oox.seed.SeedContextResolver;
import dev.oox.seed.SeedOrePredictor;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.List;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;

/**
 * OreOutline Xray 入口：一键开关（V），传统扫描 + 种子预测双引擎，
 * Fabric WorldRenderEvents.LAST 自绘亮边（不依赖 Sodium 内部实现）。
 */
public class OreOutlineXray implements ClientModInitializer {
    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger("OreOutlineXray");

    public static final String MOD_ID = "ore_outline_xray";

    private static OoxConfig config;
    private static net.minecraft.util.Identifier pointTexId = null;
    private static boolean pointTexRegistered = false;

    private static void ensurePointTexture() {
        if (pointTexRegistered) return;
        pointTexRegistered = true;
        try {
            int sz = 64;
            net.minecraft.client.texture.NativeImage img = new net.minecraft.client.texture.NativeImage(sz, sz, true);
            float c = (sz - 1) / 2f, rad = sz / 2f - 1.5f;
            // NativeImage 默认 RGBA：内存字节序是 R, G, B, A，故内存 int (little-endian) = A<<24 | B<<16 | G<<8 | R
            for (int y = 0; y < sz; y++) {
                for (int x = 0; x < sz; x++) {
                    float dx = x + 0.5f - sz / 2f, dy = y + 0.5f - sz / 2f;
                    float d = (float) Math.sqrt(dx * dx + dy * dy);
                    float rPix = sz / 2f - 0.5f;
                    float aa = rPix - d + 0.5f; // 边缘 1 像素抗锯齿过渡
                    int a = aa <= 0f ? 0 : (aa >= 1f ? 255 : Math.round(aa * 255f));
                    int rgbaMem = ((a & 0xFF) << 24) | (255 << 16) | (255 << 8) | 255;
                    img.setColor(x, y, rgbaMem);
                }
            }
            net.minecraft.client.texture.NativeImageBackedTexture tex = new net.minecraft.client.texture.NativeImageBackedTexture(img);
            pointTexId = MinecraftClient.getInstance().getTextureManager().registerDynamicTexture("oox_circle_dot", tex);
            LOGGER.info("[OOX] 圆点贴图已注册: {}", pointTexId);
        } catch (Throwable t) {
            LOGGER.warn("[OOX] 创建圆点贴图失败，回退方形", t);
        }
    }
    private static final ScanCoordinator scanner = new ScanCoordinator();
    private static final PredictionCoordinator predictor = new PredictionCoordinator();
    private static final OreOverlayRenderer overlay = new OreOverlayRenderer();
    

    private static volatile long lastWorldSeed = Long.MIN_VALUE;
    private static volatile boolean sessionDirty = true;
    private static volatile int overlayVersion = 0;
    private static volatile long lastTickTime = 0;
    private static volatile long seedQuerySentAt = 0;
    private static volatile String lastWorldKey = "";
    private static volatile boolean active = false;

    @Override
    public void onInitializeClient() {
        config = OoxConfig.load(Path.of("config", MOD_ID + ".json"));
        OoxKeybinds.register();
        OoxCommands.register();

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (client.world == null || client.player == null) return;
            handleKey(client);
            String wk = config.persistWorldData ? computeWorldKey(client) : "ephemeral_overworld";
            if (!wk.equals(lastWorldKey)) {
                lastWorldKey = wk;
                WorldDataStore.switchTo(wk);
                LOGGER.info("[OOX] 切换世界数据空间: {}", wk);
            }
            WorldDataStore.maybeAutoSave();
            tickSession(client);
            if (active && config.enabled) {
                int vmin = config.verticalRangeEnabled ? config.minY : -64;
                int vmax = config.verticalRangeEnabled ? config.maxY : 319;
                scanner.tick(client, vmin, vmax);
                predictor.tick(client, config.predictRadiusChunks);
            }
        });

        ClientChunkEvents.CHUNK_LOAD.register((world, chunk) -> {
            if (config == null || !config.enabled || !active) return;
            if (config.mode.equals("SCAN") || config.mode.equals("HYBRID")) {
                scanner.requestScan(chunk, config.minY, config.maxY);
            }
            if (config.mode.equals("SEED") || config.mode.equals("HYBRID")) {
                ChunkPos cp = chunk.getPos();
                predictor.request(cp.x, cp.z);
            }
        });

        ClientChunkEvents.CHUNK_UNLOAD.register((world, chunk) -> {
            long pos = chunk.getPos().toLong();
            scanner.unload(pos);
            predictor.unload(pos);
            overlayVersion++;
        });

        WorldRenderEvents.LAST.register(ctx -> {
            if (config == null || !config.enabled || !active) return;
            if (ctx.world() == null) return;
            boolean[] enabledKinds = enabledKinds();
            int vmin = config.verticalRangeEnabled ? config.minY : -64;
            int vmax = config.verticalRangeEnabled ? config.maxY : 319;
            overlay.render(ctx,
                    (chunkPos, cx, cz) -> resolveChunk(chunkPos, cx, cz),
                    overlayVersion ^ (config.rangeShape.hashCode() * 131) ^ (config.rangeRadiusBlocks * 7) ^ (clientPlayerBlockTickHash()),
                    config.showRadiusChunks,
                    config.fillOpacity,
                    config.lineThickness,
                    config.outlineStyle,
                    config.renderMode,
                    config.pointLabelEnabled ? config.pointLabelDistance : 0,
                    config.pointLabelTargetEnabled,
                    config.pointTargetTolerancePx,
                    config.pointTargetMaxDistance,
                    config.colorBrightness,
                    vmin, vmax, enabledKinds);
        });

        HudRenderCallback.EVENT.register((drawContext, tickDelta) -> {
            MinecraftClient client = MinecraftClient.getInstance();
            if (client.player == null) return;

            // 1) 点模式的 2D 圆点 + 上方数字（同一屏幕坐标基准，圆点永远圆、数字紧贴点上方）
            if (config.enabled && "POINT".equals(config.outlineStyle)) {
                ensurePointTexture();
                for (dev.oox.render.OreOverlayRenderer.PointMarker m : overlay.pointMarkers()) {
                    int cx = Math.round(m.sx);
                    int cy = Math.round(m.sy);
                    int size = Math.max(3, Math.round(m.radiusPx * 2f));
                    // 画白色圆形贴图并用 ColorModulator 乘出矿种颜色（RenderSystem.setShaderColor）
                    float r = ((m.rgb >> 16) & 0xFF) / 255f;
                    float g = ((m.rgb >> 8) & 0xFF) / 255f;
                    float b = (m.rgb & 0xFF) / 255f;
                    if (pointTexId != null) {
                        // 开启混合，让圆贴图的透明边缘真正透明（画出来才是光滑圆而不是方块）
                        com.mojang.blaze3d.systems.RenderSystem.enableBlend();
                        com.mojang.blaze3d.systems.RenderSystem.defaultBlendFunc();
                        com.mojang.blaze3d.systems.RenderSystem.setShaderColor(r, g, b, 1f);
                        // 显式用 (x, y, width, height, u, v, regionW, regionH, texW, texH) 重载，避免参数歧义
                        drawContext.drawTexture(pointTexId, cx - size / 2, cy - size / 2, size, size, 0f, 0f, size, size, size, size);
                        com.mojang.blaze3d.systems.RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
                        com.mojang.blaze3d.systems.RenderSystem.disableBlend();
                    } else {
                        drawContext.fill(cx - size / 2, cy - size / 2, cx + size / 2, cy + size / 2, 0xFF000000 | m.rgb);
                    }
                    if (m.label != null) {
                        int tw = client.textRenderer.getWidth(m.label);
                        int tx = Math.round(m.sx) - tw / 2;
                        int ty = Math.round(m.labelY);
                        if (m.targeted) {
                            // 准心指向的数字：黑底 + 该矿种强调色边框，文字同色提亮
                            int accent = 0xFF000000 | (m.rgb & 0xFFFFFF);
                            int textColor = brighten(m.rgb, 0.5f);
                            drawContext.fill(tx - 4, ty - 3, tx + tw + 4, ty + 11, 0xE0101010);
                            drawContext.fill(tx - 4, ty - 3, tx + tw + 4, ty - 2, accent);
                            drawContext.fill(tx - 4, ty + 10, tx + tw + 4, ty + 11, accent);
                            drawContext.drawTextWithShadow(client.textRenderer, Text.literal(m.label), tx, ty, textColor);
                        } else {
                            drawContext.drawTextWithShadow(client.textRenderer, Text.literal(m.label), tx, ty, 0xFFFFFF);
                        }
                    }
                }
            }

            if (!config.showHud) return;
            String line1 = (config.enabled ? "OOX[开] " : "OOX[关] ") + config.mode + " | 扫描 " + scanner.scannedCount()
                    + " | 预测 " + predictor.store().size()
                    + " | 队列 " + (scanner.pendingCount() + predictor.pendingCount());
            Runtime rt = Runtime.getRuntime();
            long usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
            long maxMb = rt.maxMemory() / (1024 * 1024);
            String line2 = (config.enabled ? "种子:" + (config.manualSeed.isEmpty()
                    ? (predictor.session() != null ? "自动" : "无") : config.manualSeed) : "按V或/oox on")
                    + " | 缓存区块 " + WorldDataStore.store().size()
                    + " | 堆 " + usedMb + "/" + maxMb + "M";
            int w = Math.min(340, Math.max(client.textRenderer.getWidth(line1), client.textRenderer.getWidth(line2)) + 10);
            int[] xy = computeHudXY(client, w);
            int x = xy[0], y = xy[1];
            if (config.hudBackground) {
                drawContext.fill(x - 2, y - 2, x + w, y + 26, 0x80000000);
            }
            drawContext.drawTextWithShadow(client.textRenderer, Text.literal(line1), x, y,
                    config.enabled ? 0x55FF55 : 0xAAAAAA);
            drawContext.drawTextWithShadow(client.textRenderer, Text.literal(line2), x, y + 12, 0xB0FFB0);
        });
    }

    private static int brighten(int rgb, float mix) {
        int r = Math.min(255, Math.round(((rgb >> 16) & 0xFF) * (1 - mix) + 255 * mix));
        int g = Math.min(255, Math.round(((rgb >> 8) & 0xFF) * (1 - mix) + 255 * mix));
        int b = Math.min(255, Math.round((rgb & 0xFF) * (1 - mix) + 255 * mix));
        return (r << 16) | (g << 8) | b;
    }

    private static int clientPlayerBlockTickHash() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null) return 0;
        var cp = mc.gameRenderer.getCamera().getPos();
        return ((int) Math.floor(cp.x) >> 2) * 73856093 ^ ((int) Math.floor(cp.y) >> 2) * 19349663 ^ ((int) Math.floor(cp.z) >> 2) * 83492791;
    }

    private static int[] computeHudXY(MinecraftClient client, int w) {
        int sw = client.getWindow().getScaledWidth();
        int sh = client.getWindow().getScaledHeight();
        int h = 26;
        int x, y;
        switch (config.hudPos == null ? "TOP_LEFT" : config.hudPos) {
            case "BOTTOM_LEFT" -> { x = 6; y = sh - h - 32; }
            case "TOP_RIGHT" -> { x = sw - w - 6; y = 6; }
            case "BOTTOM_RIGHT" -> { x = sw - w - 6; y = sh - h - 32; }
            case "CENTER" -> { x = (sw - w) / 2; y = (sh - h) / 2; }
            case "CUSTOM" -> {
                x = Math.round(config.hudX * sw);
                y = Math.round(config.hudY * sh);
            }
            default -> { x = 6; y = 46; }
        }
        x = Math.max(0, Math.min(sw - w, x));
        y = Math.max(0, Math.min(sh - h, y));
        return new int[]{x, y};
    }

    // ---- 配置与开关 ----

    public static OoxConfig config() {
        return config;
    }

    public static boolean isActive() {
        return active;
    }

    public static void setEnabled(boolean on) {
        if (config == null) return;
        LOGGER.info("[OOX] setEnabled({}), mode={}, world={}", on, config.mode, MinecraftClient.getInstance().world);
        config.enabled = on;
        config.save();
        if (on) {
            active = true;
            rescan();
        } else {
            active = false;
            scanner.clear();
            predictor.clear();
            overlay.clear();
            mergeCache.clear();
        }
        overlayVersion++;
    }

    public static void rescan() {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.world == null || client.player == null) return;
        sessionDirty = true;
        mergeCache.clear();
        scanner.clearQueueOnly();
        predictor.clear();
        if (config.mode.equals("SEED") || config.mode.equals("HYBRID")) {
            // 先解析一次会话并激活预测器，再投递任务（否则 request 会被 active=false 丢弃）
            long ws = resolveSeed(client);
            SeedContextResolver.Context ctx = SeedContextResolver.fromIntegratedServer(client);
            if (ctx == null && ws != Long.MIN_VALUE) {
                ctx = SeedContextResolver.fromVanillaDefaults(ws, client.world.getRegistryKey().getValue().getPath().equals("the_nether"));
            }
            if (ctx != null) {
                lastWorldSeed = ctx.seed;
                sessionDirty = false;
                predictor.setSession(new SeedOrePredictor.Session(ctx));
            } else {
                LOGGER.warn("[OOX] rescan 时种子上下文创建失败 (manualSeed='{}')", config.manualSeed);
            }
        }
        predictor.setActive(config.mode.equals("SEED") || config.mode.equals("HYBRID"));
        if (config.mode.equals("SCAN") || config.mode.equals("HYBRID")) {
            scanner.rescanAround(client, config.verticalRangeEnabled ? config.minY : -64,
                        config.verticalRangeEnabled ? config.maxY : 319);
        }
        if (config.mode.equals("SEED") || config.mode.equals("HYBRID")) {
            int pcx = client.player.getBlockX() >> 4;
            int pcz = client.player.getBlockZ() >> 4;
            int r = config.predictRadiusChunks;
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    predictor.request(pcx + dx, pcz + dz);
                }
            }
        }
        overlayVersion++;
    }

    public static void onConfigChanged() {
        if (config == null) return;
        scanner.setScanRadius(config.scanRadiusChunks);
        scanner.setEnabledKinds(enabledKinds());
        predictor.setEnabledKinds(enabledKinds());
        overlay.clear();
        sessionDirty = true;
        if (predictor.session() != null && predictor.session().ctx != null) {
            predictor.session().clearCaches();
        }
        overlayVersion++;
        if (config.enabled) {
            rescan();
        }
    }

    // ---- 每 tick ----

    private static long lastToggleKeyMs = 0, lastRenderKeyMs = 0, lastFaceKeyMs = 0, lastSearchKeyMs = 0;

    private static void handleKey(MinecraftClient client) {
        if (OoxKeybinds.toggle == null) return;
        long now = System.currentTimeMillis();
        boolean t = false, r = false, b = false, g = false;
        while (OoxKeybinds.toggle.wasPressed()) t = true;
        while (OoxKeybinds.cycleRender != null && OoxKeybinds.cycleRender.wasPressed()) r = true;
        while (OoxKeybinds.cycleBorderFace != null && OoxKeybinds.cycleBorderFace.wasPressed()) b = true;
        while (OoxKeybinds.cycleSearch != null && OoxKeybinds.cycleSearch.wasPressed()) g = true;

        // 防抖：触屏虚拟按键单次点击经常触发两次（1~2 帧内连开两次变关），400ms 内同键重复触发直接忽略
        if (t && now - lastToggleKeyMs > 400) {
            lastToggleKeyMs = now;
            setEnabled(!config.enabled);
            String mname = switch (config.mode) {
                case "SCAN" -> "传统扫描";
                case "SEED" -> "种子预测";
                default -> "混合";
            };
            toast(client, (config.enabled ? "开启（当前：" + mname + "）" : "关闭"),
                    config.enabled ? Formatting.GREEN : Formatting.RED);
        }
        if (r && now - lastRenderKeyMs > 400) {
            lastRenderKeyMs = now;
                String[] order = {"PER_BLOCK", "CLUSTER", "VEIN_BOX", "POINT"};
                int idx = 0;
                for (int i = 0; i < order.length; i++) if (order[i].equals(config.outlineStyle)) idx = i;
                config.outlineStyle = order[(idx + 1) % order.length];
                config.save();
                onConfigChanged();
                String[] names = {"逐方块框线", "矿簇描边", "矿簇外接框", "点模式"};
                toast(client, "渲染样式：" + names[(idx + 1) % names.length], Formatting.AQUA);
        }
        // 边框/面快速切换：BORDER <-> FACE
        if (b && now - lastFaceKeyMs > 400) {
            lastFaceKeyMs = now;
                config.renderMode = "FACE".equals(config.renderMode) ? "BORDER" : "FACE";
                config.save();
                onConfigChanged();
                toast(client, "渲染方式：" + ("FACE".equals(config.renderMode) ? "面渲染" : "边框渲染"), Formatting.YELLOW);
        }
        // 扫描模式轮换：SCAN -> HYBRID -> SEED
        if (g && now - lastSearchKeyMs > 400) {
            lastSearchKeyMs = now;
                String next = switch (config.mode) {
                    case "SCAN" -> "HYBRID";
                    case "HYBRID" -> "SEED";
                    default -> "SCAN";
                };
                config.mode = next;
                config.save();
                onConfigChanged();
                String label = switch (next) {
                    case "SCAN" -> "传统扫描";
                    case "HYBRID" -> "混合（扫描+预测）";
                    default -> "种子预测";
                };
                toast(client, "搜索模式：" + label + (config.enabled ? "" : "（透视未开启）"), Formatting.GOLD);
        }
    }

    private static void toast(MinecraftClient client, String text, Formatting color) {
        if (client.player != null) {
            client.player.sendMessage(Text.literal("[OOX] " + text).formatted(color), true);
        }
    }

    private static void tickSession(MinecraftClient client) {
        if (!config.enabled) return;
        active = true;
        long now = System.currentTimeMillis();
        if (now - lastTickTime < 250 && !sessionDirty) return;
        lastTickTime = now;

        boolean needSeedMode = config.mode.equals("SEED") || config.mode.equals("HYBRID");
        if (!needSeedMode) {
            if (predictor.session() != null) {
                predictor.setSession(null);
                predictor.setActive(false);
            }
            sessionDirty = false;
            return;
        }

        long worldSeed = resolveSeed(client);
        if (sessionDirty || worldSeed != lastWorldSeed) {
            lastWorldSeed = worldSeed;
            sessionDirty = false;
            SeedContextResolver.Context ctx = null;
            if (worldSeed != Long.MIN_VALUE) {
                // 单人：集成服务端真实生成器
                ctx = SeedContextResolver.fromIntegratedServer(client);
                if (ctx != null && ctx.seed != worldSeed) {
                    // 集成服务端种子与配置不一致时，以集成服务端为准
                    worldSeed = ctx.seed;
                }
                if (ctx == null) {
                    boolean nether = client.world != null
                            && client.world.getRegistryKey().getValue().getPath().equals("the_nether");
                    ctx = SeedContextResolver.fromVanillaDefaults(worldSeed, nether);
                }
            }
            if (ctx == null) {
                LOGGER.warn("[OOX] 种子上下文为 null（种子={}，world={}），预测不可用", worldSeed, client.world.getRegistryKey());
                predictor.setSession(null);
                predictor.setActive(false);
            } else {
                LOGGER.info("[OOX] 种子上下文已建立: seed={}, authentic={}, gen={}, 预测区块半径={}",
                        ctx.seed, ctx.authentic, ctx.generator.getClass().getSimpleName(), config.predictRadiusChunks);
                predictor.setSession(new SeedOrePredictor.Session(ctx));
                predictor.setActive(true);
            }
            overlayVersion++;
        }
    }

    /** 解析当前应使用的世界种子：优先手动输入，其次集成服务端，最后不可用。 */
    private static long resolveSeed(MinecraftClient client) {
        if (config.manualSeed != null && !config.manualSeed.isEmpty()) {
            try {
                return Long.parseLong(config.manualSeed.trim());
            } catch (NumberFormatException ignored) {
            }
        }
        try {
            if (client.getServer() != null && client.world != null) {
                var sw = client.getServer().getWorld(client.world.getRegistryKey());
                if (sw != null) return sw.getSeed();
            }
        } catch (Throwable ignored) {
        }
        return Long.MIN_VALUE;
    }

    // ---- 数据合并 ----

    private static final java.util.Map<Long, CachedMerged> mergeCache = new java.util.HashMap<>();

    private static final class CachedMerged {
        ChunkOreData srcScanned, srcPred;
        ChunkOreData merged;
        int lastShapeHash = Integer.MIN_VALUE;
        int lastQx = Integer.MIN_VALUE, lastQy = Integer.MIN_VALUE, lastQz = Integer.MIN_VALUE;
        ChunkOreData finalOut;
    }

    private static ChunkOreData resolveChunk(long chunkPos, int cx, int cz) {
        ChunkOreData scanned = scanner.store().get(chunkPos);
        ChunkOreData predicted = predictor.store().get(chunkPos);
        CachedMerged c = mergeCache.get(chunkPos);
        if (c == null) { c = new CachedMerged(); mergeCache.put(chunkPos, c); }
        if (c.srcScanned != scanned || c.srcPred != predicted || (scanned == null && predicted == null)) {
            c.srcScanned = scanned; c.srcPred = predicted;
            if (scanned != null) {
                c.merged = (predicted == null) ? filterTombstones(scanned) : merge(scanned, predicted);
            } else {
                c.merged = predicted == null ? null : filterTombstones(predicted);
            }
            c.finalOut = null; // 失效范围缓存
        }
        if (c.merged == null) return null;
        String shape = config.rangeShape;
        if (shape == null || "OFF".equals(shape)) return c.merged;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null) return c.merged;
        var cam = client.gameRenderer.getCamera().getPos();
        // 镜头每移动 2 格才重新过滤一次（之前每帧重建新列表导致海量临时对象）
        int qx = (int) Math.floor(cam.x) >> 1, qy = (int) Math.floor(cam.y) >> 1, qz = (int) Math.floor(cam.z) >> 1;
        int sh = shape.hashCode() * 31 + config.rangeRadiusBlocks;
        if (c.finalOut == null || c.lastShapeHash != sh || c.lastQx != qx || c.lastQy != qy || c.lastQz != qz) {
            c.lastShapeHash = sh; c.lastQx = qx; c.lastQy = qy; c.lastQz = qz;
            c.finalOut = filterByShape(c.merged, cam.x, cam.y, cam.z, shape, config.rangeRadiusBlocks);
        }
        return c.finalOut;
    }

    private static ChunkOreData filterByShape(ChunkOreData data, double px, double py, double pz,
                                              String shape, int radius) {
        double r2 = (double) radius * radius;
        boolean isSphere = "SPHERE".equals(shape);
        EnumMap<OreKind, List<ChunkOreData.OrePos>> out = new EnumMap<>(OreKind.class);
        for (var e : data.byKind.entrySet()) {
            List<ChunkOreData.OrePos> list = new java.util.ArrayList<>();
            for (ChunkOreData.OrePos p : e.getValue()) {
                double dx = (p.x + 0.5) - px, dz = (p.z + 0.5) - pz;
                double d2 = dx * dx + dz * dz;
                if (isSphere) { double dy = (p.y + 0.5) - py; d2 += dy * dy; }
                if (d2 <= r2) list.add(p);
            }
            if (!list.isEmpty()) out.put(e.getKey(), list);
        }
        return new ChunkOreData(data.chunkPos, out);
    }

    /** 按玩家半径的球形/柱形范围过滤矿点（渲染时过滤，数据层保留完整扫描结果）。 */
    private static ChunkOreData applyRangeShape(ChunkOreData data) {
        String shape = config.rangeShape;
        if (shape == null || "OFF".equals(shape)) return data;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null) return data;
        var camPos = client.gameRenderer.getCamera().getPos();
        double px = camPos.x, py = camPos.y, pz = camPos.z;
        double r = config.rangeRadiusBlocks;
        double r2 = r * r;

        // 快速跳过整区块完全在球外的（圆柱按水平距离）
        boolean isSphere = "SPHERE".equals(shape);
        double minCx = (data.chunkPos == 0 ? 0 : 0); // chunkPos 拆坐标交给外部循环保证，这里直接逐矿点判断即可
        EnumMap<OreKind, List<ChunkOreData.OrePos>> out = new EnumMap<>(OreKind.class);
        boolean changed = false;
        for (var e : data.byKind.entrySet()) {
            java.util.ArrayList<ChunkOreData.OrePos> list = new java.util.ArrayList<>(e.getValue().size());
            for (ChunkOreData.OrePos p : e.getValue()) {
                double dx = (p.x + 0.5) - px;
                double dz = (p.z + 0.5) - pz;
                double d2 = dx * dx + dz * dz;
                if (isSphere) {
                    double dy = (p.y + 0.5) - py;
                    d2 += dy * dy;
                }
                if (d2 <= r2) {
                    list.add(p);
                } else {
                    changed = true;
                }
            }
            if (!list.isEmpty()) out.put(e.getKey(), list);
        }
        return changed ? new ChunkOreData(data.chunkPos, out) : data;
    }

    private static ChunkOreData merge(ChunkOreData scanned, ChunkOreData predicted) {
        EnumMap<OreKind, List<ChunkOreData.OrePos>> merged = new EnumMap<>(OreKind.class);
        java.util.HashSet<Long> seen = new java.util.HashSet<>();
        for (var e : scanned.byKind.entrySet()) {
            merged.put(e.getKey(), new java.util.ArrayList<>(e.getValue()));
            for (ChunkOreData.OrePos p : e.getValue()) {
                seen.add(BlockPos.asLong(p.x, p.y, p.z));
            }
        }
        for (var e : predicted.byKind.entrySet()) {
            for (ChunkOreData.OrePos p : e.getValue()) {
                if (seen.add(BlockPos.asLong(p.x, p.y, p.z))) {
                    merged.computeIfAbsent(e.getKey(), k -> new java.util.ArrayList<>()).add(p);
                }
            }
        }
        return new ChunkOreData(scanned.chunkPos, merged);
    }

    private static ChunkOreData filterTombstones(ChunkOreData data) {
        EnumMap<OreKind, List<ChunkOreData.OrePos>> out = new EnumMap<>(OreKind.class);
        boolean changed = false;
        for (var e : data.byKind.entrySet()) {
            java.util.ArrayList<ChunkOreData.OrePos> list = new java.util.ArrayList<>(e.getValue().size());
            for (ChunkOreData.OrePos p : e.getValue()) {
                if (WorldDataStore.tombstones().isDead(p.x, p.y, p.z)) {
                    changed = true;
                    continue;
                }
                list.add(p);
            }
            if (!list.isEmpty()) out.put(e.getKey(), list);
        }
        return changed ? new ChunkOreData(data.chunkPos, out) : data;
    }

    private static boolean[] enabledKinds() {
        return OreKind.enabledArray(k -> config.isOreEnabled(k.id));
    }

    /**
     * 收到聊天消息时尝试解析 /seed 回复，自动填入 manualSeed。
     * 支持 "Seed: 123"、"种子: 123"、"种子是: -99"、"The seed is: 123" 等以数字结尾的文本。
     */
    public static void onChatMessage(String raw) {
        if (config == null || raw == null || !config.autoCaptureSeed) return;
        String lower = raw.toLowerCase(java.util.Locale.ROOT);
        if (!lower.contains("seed") && !raw.contains("种子")) return;
        long now = System.currentTimeMillis();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(-?\\d{1,19})\\s*$").matcher(raw.trim());
        if (m.find()) {
            try {
                long seedVal = Long.parseLong(m.group(1));
                config.manualSeed = Long.toString(seedVal);
                config.save();
                seedQuerySentAt = 0;
                LOGGER.info("[OOX] 已从聊天回复自动填入种子: {}", seedVal);
                MinecraftClient mc = MinecraftClient.getInstance();
                if (mc.player != null) {
                    mc.player.sendMessage(Text.literal("[OOX] 已自动填入种子: " + seedVal).formatted(Formatting.GREEN), false);
                }
                sessionDirty = true;
                if (config.enabled && (config.mode.equals("SEED") || config.mode.equals("HYBRID"))) {
                    rescan();
                }
            } catch (NumberFormatException ignored) {
            }
        }
    }

    /** 用户发送 /seed 命令时调用（用于多人记录查询时间）。 */
    public static void onCommandSent(String command) {
        if (command == null) return;
        String c = command.trim();
        if (c.equals("seed") || c.equals("/seed")) {
            seedQuerySentAt = System.currentTimeMillis();
        }
    }

    /** 当前世界唯一标识：单人=存档名，多人=服务器地址，附加维度名。 */
    private static String computeWorldKey(MinecraftClient client) {
        String dim = "overworld";
        try {
            if (client.world != null) dim = client.world.getRegistryKey().getValue().getPath();
        } catch (Throwable ignored) {}
        String base;
        try {
            if (client.getServer() != null) {
                base = "SP_" + client.getServer().getSaveProperties().getLevelName();
            } else if (client.getNetworkHandler() != null) {
                var info = client.getCurrentServerEntry();
                base = (info != null && info.address != null) ? ("MP_" + info.address) : "MP_unknown";
            } else {
                base = "UNKNOWN";
            }
        } catch (Throwable t) {
            base = "UNKNOWN";
        }
        return base + "_" + dim;
    }

    public static void notifyWorldStoreSwitched() {
        scanner.clearLocalQueue();
        predictor.clear();
        overlay.clear();
        overlayVersion++;
        sessionDirty = true;
        lastWorldKey = computeWorldKey(MinecraftClient.getInstance());
        if (config != null && config.enabled) rescan();
    }

    // ---- 方块变化回调（由 WorldChunkMixin 调用） ----

    public static void onBlockChanged(BlockPos pos, BlockState oldState, BlockState newState) {
        if (config == null) return;
        try {
            OreKind oldKind = OreKind.of(oldState.getBlock());
            OreKind newKind = OreKind.of(newState.getBlock());
            if (oldKind != null && newKind == null) {
                WorldDataStore.tombstones().addDead(pos.getX(), pos.getY(), pos.getZ());
                long cp = ChunkPos.toLong(pos.getX() >> 4, pos.getZ() >> 4);
                ChunkOreData existing = resolveChunk(cp, pos.getX() >> 4, pos.getZ() >> 4);
                if (existing != null) {
                    EnumMap<OreKind, List<ChunkOreData.OrePos>> out = new EnumMap<>(OreKind.class);
                    for (var e : existing.byKind.entrySet()) {
                        java.util.ArrayList<ChunkOreData.OrePos> list = new java.util.ArrayList<>();
                        for (ChunkOreData.OrePos p : e.getValue()) {
                            if (p.x == pos.getX() && p.y == pos.getY() && p.z == pos.getZ()) continue;
                            list.add(p);
                        }
                        if (!list.isEmpty()) out.put(e.getKey(), list);
                    }
                    ChunkOreData updated = new ChunkOreData(cp, out);
                    if (scanner.store().get(cp) != null) scanner.store().put(updated);
                    if (predictor.store().get(cp) != null) predictor.store().put(updated);
                }
                overlayVersion++;
            } else if (oldKind == null && newKind != null) {
                long cp = ChunkPos.toLong(pos.getX() >> 4, pos.getZ() >> 4);
                ChunkOreData existing = resolveChunk(cp, pos.getX() >> 4, pos.getZ() >> 4);
                if (existing != null) {
                    EnumMap<OreKind, List<ChunkOreData.OrePos>> out = new EnumMap<>(OreKind.class);
                    for (var e : existing.byKind.entrySet()) {
                        out.put(e.getKey(), new java.util.ArrayList<>(e.getValue()));
                    }
                    out.computeIfAbsent(newKind, k -> new java.util.ArrayList<>())
                            .add(new ChunkOreData.OrePos(pos.getX(), pos.getY(), pos.getZ(), newKind));
                    ChunkOreData updated = new ChunkOreData(cp, out);
                    if (scanner.store().get(cp) != null) scanner.store().put(updated);
                    if (predictor.store().get(cp) != null) predictor.store().put(updated);
                }
                overlayVersion++;
            }
        } catch (Throwable ignored) {
        }
    }
}
