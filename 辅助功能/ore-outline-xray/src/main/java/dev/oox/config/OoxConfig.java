package dev.oox.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

public final class OoxConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public boolean enabled = false;
    /** SCAN = 传统扫描，SEED = 种子预测，HYBRID = 混合 */
    public String mode = "HYBRID";
    public int scanRadiusChunks = 4;
    public int predictRadiusChunks = 6;
    public int showRadiusChunks = 8;
    public boolean verticalRangeEnabled = false;
    public int minY = -64;
    public int maxY = 320;
    /** PER_BLOCK = 逐块细线框，CHUNK_OUTLINE = 仅区块级外轮廓 */
    public String outlineStyle = "PER_BLOCK";
    /** 线框呈现方式：BORDER=边框线框 / FACE=面渲染（仅矿簇外露面，矿间内面不画） */
    public String renderMode = "BORDER";
    /** 点模式下，距离玩家多少格以内显示矿簇数量数字（默认 8 格 = 0.5 区块） */
    public boolean pointLabelEnabled = true;
    public int pointLabelDistance = 8;
    /** 点模式下：准心对准矿簇时显示其数字（即使超出普通显示距离） */
    public boolean pointLabelTargetEnabled = true;
    /** 准心锁定容差（屏幕像素半径，值越大越容易对准点；也支持直接看矿簇方块） */
    public int pointTargetTolerancePx = 20;
    public int pointTargetMaxDistance = 30;
    public float lineThickness = 0.045f;
    public float fillOpacity = 0.15f;
    public boolean antiXrayAssist = false;
    public String manualSeed = "";
    public boolean autoCaptureSeed = true;
    public boolean persistWorldData = true;
    public boolean autoQuerySeedOnServer = false;
    public boolean autoSeedSelfCheck = true;
    public boolean showHud = true;
    public boolean hudBackground = true;
    /** HUD 预设位置：TOP_LEFT / BOTTOM_LEFT / TOP_RIGHT / BOTTOM_RIGHT / CENTER */
    public String hudPos = "TOP_LEFT";
    public float hudX = 0.01f;
    public float hudY = 0.06f;
    /** 颜色亮度倍率 0.2 ~ 1.0（1.0 最亮，默认 0.75 防止刺眼） */
    public float colorBrightness = 0.75f;
    /** 距离过滤：OFF / SPHERE（球形半径） / CYLINDER（水平圆柱，忽略上下距离） */
    public String rangeShape = "OFF";
    public int rangeRadiusBlocks = 32;
    public Map<String, Boolean> enabledOres = new LinkedHashMap<>();

    private transient Path file;

    public static OoxConfig load(Path path) {
        OoxConfig cfg = new OoxConfig();
        cfg.file = path;
        try {
            if (Files.exists(path)) {
                OoxConfig parsed = GSON.fromJson(Files.readString(path, StandardCharsets.UTF_8), OoxConfig.class);
                if (parsed != null) {
                    parsed.file = path;
                    if (parsed.enabledOres != null) parsed.enabledOres.forEach(cfg::putOre);
                    return parsed;
                }
            }
        } catch (Exception e) {
            // 配置损坏时回退默认值，不阻断游戏启动
        }
        cfg.save();
        return cfg;
    }

    private void putOre(String k, Boolean v) { if (v != null) enabledOres.put(k, v); }

    public boolean isOreEnabled(String id) {
        Boolean b = enabledOres.get(id);
        return b == null || b;
    }

    public void setOreEnabled(String id, boolean on) {
        enabledOres.put(id, on);
    }

    public void save() {
        if (file == null) return;
        try {
            if (file.getParent() != null) Files.createDirectories(file.getParent());
            Files.writeString(file, GSON.toJson(this), StandardCharsets.UTF_8);
        } catch (IOException e) {
            // 静默失败，避免破坏游戏流程
        }
    }
}
