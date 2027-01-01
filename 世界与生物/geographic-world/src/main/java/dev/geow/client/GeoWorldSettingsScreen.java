package dev.geow.client;

import dev.geow.GeoConfig;
import dev.geow.geo.PreviewClimateMap;
import dev.geow.world.GeoWorldParams;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.Drawable;
import net.minecraft.client.gui.Element;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.SliderWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;

/**
 * 开档前「地理世界设置」界面（桌面优先布局 0.4.0-pc-ui）。
 * - PC 宽屏（宽度 ≥ 840）三栏卡片：左「尺度与天文」5 滑块 + 种子输入；
 *   中「物理与功能开关」风场/矿物/高度档位/动画/预设档位；
 *   右「气候与自然带预览」大图 + 赤道线与出生纬度线 + 双行图例；
 * - 窄屏（< 840）自动退化为紧凑双栏，避免控件重叠；
 * - 不透明实色卡片与整页背景，动画开关可即时关闭入场滑入与点击反馈。
 */
public class GeoWorldSettingsScreen extends Screen {
    private final Screen parent;
    private GeoWorldParams p;
    private TextFieldWidget worldSeedInput;
    private long renderOpenMs;
    private boolean previewDirty = true;
    private final int[] previewColors = new int[PreviewClimateMap.W * PreviewClimateMap.H];

    private final List<SliderWidget> sliders = new ArrayList<>();
    private SliderWidget sCycle, sLat, sYear, sObliq, sPlate;
    private ButtonWidget btnPhys, btnOre, btnHeight, btnAnim, btnBalanced, btnGrand;

    private boolean wideLayout = true;
    private int panelLeft = 0, panelTop = 0, panelWidth = 860, panelHeight = 400;
    private int previewX, previewY, previewW, previewH;

    public GeoWorldSettingsScreen(Screen parent, GeoWorldParams params) {
        super(Text.literal("地理世界参数设置"));
        this.parent = parent;
        this.p = GeoWorldParams.readNbt(params.toNbt());
        this.renderOpenMs = System.currentTimeMillis();
    }

    @Override
    protected void init() {
        super.init();
        sliders.clear();
        previewDirty = true;

        wideLayout = (width >= 840 && height >= 380);

        if (wideLayout) {
            // ===== 桌面三栏布局 =====
            panelWidth = 880;
            panelHeight = Math.min(height - 30, 430);
            panelLeft = (width - panelWidth) / 2;
            panelTop = (height - panelHeight) / 2 - 4;

            int cardTop = panelTop + 52;
            int gap = 12;
            int col1W = 256, col2W = 208;
            int col3W = panelWidth - gap * 4 - col1W - col2W; // 剩余给预览卡
            int col1X = panelLeft + gap;
            int col2X = col1X + col1W + gap;
            int col3X = col2X + col2W + gap;
            int cardH = panelHeight - 52 - 62;

            // 左栏：尺度与天文滑块（标签文字用左侧标题或滑块内嵌）
            int sW = col1W - 24;
            sCycle = addDrawableChild(makeSlider(col1X + 12, cardTop + 28, sW, "纬度循环周期 L", p.cycleL, 240000, 480000, v -> { p.cycleL = Math.round(v); previewDirty = true; }));
            sLat   = addDrawableChild(makeSlider(col1X + 12, cardTop + 62, sW, "出生纬度", p.spawnLatDeg, -45.0, 45.0, v -> { p.spawnLatDeg = round1(v); previewDirty = true; }));
            sYear  = addDrawableChild(makeSlider(col1X + 12, cardTop + 96, sW, "一年游戏天数", p.yearDays, 48.0, 192.0, v -> { p.yearDays = Math.round(v); previewDirty = true; }));
            sObliq = addDrawableChild(makeSlider(col1X + 12, cardTop + 130, sW, "黄赤交角 ε", p.obliquityDeg, 0.0, 40.0, v -> { p.obliquityDeg = round2(v); previewDirty = true; }));
            sPlate = addDrawableChild(makeSlider(col1X + 12, cardTop + 164, sW, "山系强度", p.plateStrength, 0.4, 1.8, v -> { p.plateStrength = round2(v); previewDirty = true; }));

            worldSeedInput = new TextFieldWidget(textRenderer, col1X + 12, cardTop + 204, sW, 20, Text.literal("世界种子"));
            worldSeedInput.setMaxLength(32);
            worldSeedInput.setPlaceholder(Text.literal("世界种子（留空随机）"));
            worldSeedInput.setText(p.worldSeed == 0L ? "" : Long.toString(p.worldSeed));
            worldSeedInput.setChangedListener(s -> previewDirty = true);
            addDrawableChild(worldSeedInput);

            // 中栏：物理与功能开关 + 高度档位 + 预设档位 + 动画开关
            int bW = col2W - 24;
            btnPhys = addDrawableChild(AnimButton.of(col2X + 12, cardTop + 28, bW, 24, physLabel(), b -> {
                p.physicalWindEnabled = !p.physicalWindEnabled;
                b.setMessage(physLabel());
            }));
            btnOre = addDrawableChild(AnimButton.of(col2X + 12, cardTop + 60, bW, 24, oreLabel(), b -> {
                p.oreGeoEnabled = !p.oreGeoEnabled;
                b.setMessage(oreLabel());
            }));
            btnHeight = addDrawableChild(AnimButton.of(col2X + 12, cardTop + 92, bW, 24, heightLabel(), b -> {
                int[] tops = {448, 512, 576, 640};
                int idx = 0;
                for (int i = 0; i < tops.length; i++) if (Math.abs(tops[i] - p.worldHeightTop) < 2) idx = i;
                p.worldHeightTop = tops[(idx + 1) % tops.length];
                b.setMessage(heightLabel());
            }));
            btnAnim = addDrawableChild(AnimButton.of(col2X + 12, cardTop + 124, bW, 24, animLabel(), b -> {
                GeoConfig.get().uiAnimationsEnabled = !GeoConfig.get().uiAnimationsEnabled;
                GeoConfig.get().save();
                b.setMessage(animLabel());
            }));

            ctxPlaceholderPresets(col2X + 12, cardTop + 162, bW);

            // 右栏：大图预览
            previewW = col3W - 28;
            previewH = (int) (previewW * (double) PreviewClimateMap.H / PreviewClimateMap.W);
            int maxPH = cardH - 76;
            if (previewH > maxPH) { previewH = maxPH; previewW = (int) (previewH * (double) PreviewClimateMap.W / PreviewClimateMap.H); }
            previewX = col3X + (col3W - previewW) / 2;
            previewY = cardTop + 30;

            // 底部操作按钮
            int by = panelTop + panelHeight - 42;
            addDrawableChild(AnimButton.of(width / 2 - 170, by, 160, 26, Text.literal("保存并返回"), b -> applyAndClose(true)));
            addDrawableChild(AnimButton.of(width / 2 + 10, by, 160, 26, Text.literal("放弃更改"), b -> applyAndClose(false)));

        } else {
            // ===== 窄屏兼容（手机测试用） =====
            int lx = Math.max(12, width / 2 - 220);
            int sW = Math.min(185, Math.max(130, width / 2 - lx - 12));
            sCycle = addDrawableChild(makeSlider(lx, 46, sW, "纬度周期L", p.cycleL, 240000, 480000, v -> { p.cycleL = Math.round(v); previewDirty = true; }));
            sLat   = addDrawableChild(makeSlider(lx, 72, sW, "出生纬度", p.spawnLatDeg, -45.0, 45.0, v -> { p.spawnLatDeg = round1(v); previewDirty = true; }));
            sYear  = addDrawableChild(makeSlider(lx, 98, sW, "一年天数", p.yearDays, 48.0, 192.0, v -> { p.yearDays = Math.round(v); previewDirty = true; }));
            sObliq = addDrawableChild(makeSlider(lx, 124, sW, "黄赤交角ε", p.obliquityDeg, 0.0, 40.0, v -> { p.obliquityDeg = round2(v); previewDirty = true; }));
            sPlate = addDrawableChild(makeSlider(lx, 150, sW, "山系强度", p.plateStrength, 0.4, 1.8, v -> { p.plateStrength = round2(v); previewDirty = true; }));

            worldSeedInput = new TextFieldWidget(textRenderer, lx, 176, sW, 20, Text.literal("世界种子"));
            worldSeedInput.setMaxLength(32);
            worldSeedInput.setPlaceholder(Text.literal("种子(留空随机)"));
            worldSeedInput.setText(p.worldSeed == 0L ? "" : Long.toString(p.worldSeed));
            worldSeedInput.setChangedListener(s -> previewDirty = true);
            addDrawableChild(worldSeedInput);

            int rx = Math.min(width - 186, lx + sW + 12);
            btnPhys = addDrawableChild(AnimButton.of(rx, 46, 178, 21, physLabel(), b -> { p.physicalWindEnabled = !p.physicalWindEnabled; b.setMessage(physLabel()); }));
            btnOre = addDrawableChild(AnimButton.of(rx, 71, 178, 21, oreLabel(), b -> { p.oreGeoEnabled = !p.oreGeoEnabled; b.setMessage(oreLabel()); }));
            btnHeight = addDrawableChild(AnimButton.of(rx, 96, 178, 21, heightLabel(), b -> {
                p.worldHeightTop = (p.worldHeightTop == 448) ? 512 : (p.worldHeightTop == 512 ? 576 : (p.worldHeightTop == 576 ? 640 : 448));
                b.setMessage(heightLabel());
            }));
            btnAnim = addDrawableChild(AnimButton.of(rx, 121, 178, 21, animLabel(), b -> {
                GeoConfig.get().uiAnimationsEnabled = !GeoConfig.get().uiAnimationsEnabled;
                GeoConfig.get().save();
                b.setMessage(animLabel());
            }));
            btnBalanced = addDrawableChild(AnimButton.of(rx, 146, 178, 21, Text.literal("均衡推荐预设"), b -> applyPreset("balanced")));
            btnGrand = addDrawableChild(AnimButton.of(rx, 171, 178, 21, Text.literal("宏大探索预设"), b -> applyPreset("grand")));

            previewW = Math.min(120, Math.max(92, width - (rx + 178) - 12));
            previewH = (int) (previewW * 84.0 / 144.0);
            previewX = width - previewW - 6;
            previewY = 48;
            if (previewX < rx + 178) { previewW = 86; previewH = 50; previewX = width - previewW - 4; }

            int by = height - 36;
            addDrawableChild(AnimButton.of(width / 2 - 160, by, 152, 24, Text.literal("保存并返回"), b -> applyAndClose(true)));
            addDrawableChild(AnimButton.of(width / 2 + 8, by, 152, 24, Text.literal("放弃更改"), b -> applyAndClose(false)));
        }
    }

    private void ctxPlaceholderPresets(int x, int y, int w) {
        btnBalanced = addDrawableChild(AnimButton.of(x, y, (w - 6) / 2, 24, Text.literal("均衡预设"), b -> applyPreset("balanced")));
        btnGrand = addDrawableChild(AnimButton.of(x + (w + 6) / 2, y, (w - 6) / 2, 24, Text.literal("宏大预设"), b -> applyPreset("grand")));
    }

    private void applyPreset(String kind) {
        if ("grand".equals(kind)) {
            // 宏大探索档：更大纬度周期、更高大陆比例、增强山系
            p.cycleL = 300000.0;
            p.spawnLatDeg = 40.0;
            p.yearDays = 120.0;
            p.obliquityDeg = 23.44;
            p.plateStrength = 1.35;
            p.landFraction = 0.52;
            p.worldHeightTop = 640;
            p.physicalWindEnabled = true;
        } else {
            // 均衡档：PC 默认舒适尺度
            p.cycleL = 240000.0;
            p.spawnLatDeg = 40.0;
            p.yearDays = 96.0;
            p.obliquityDeg = 23.44;
            p.plateStrength = 1.0;
            p.landFraction = 0.45;
            p.worldHeightTop = 576;
            p.physicalWindEnabled = true;
        }
        refreshSlidersInPlace();
    }

    private void refreshSlidersInPlace() {
        setSliderNorm(sCycle, p.cycleL, 240000, 480000, "纬度循环周期 L");
        setSliderNorm(sLat, p.spawnLatDeg, -45.0, 45.0, "出生纬度");
        setSliderNorm(sYear, p.yearDays, 48.0, 192.0, "一年游戏天数");
        setSliderNorm(sObliq, p.obliquityDeg, 0.0, 40.0, "黄赤交角 ε");
        setSliderNorm(sPlate, p.plateStrength, 0.4, 1.8, "山系强度");
        btnPhys.setMessage(physLabel());
        btnOre.setMessage(oreLabel());
        btnHeight.setMessage(heightLabel());
        btnAnim.setMessage(animLabel());
        previewDirty = true;
    }

    private void setSliderNorm(SliderWidget sl, double val, double min, double max, String label) {
        if (sl == null) return;
        double norm = Math.max(0.0, Math.min(1.0, (val - min) / (max - min)));
        try {
            java.lang.reflect.Field f = SliderWidget.class.getDeclaredField("value");
            f.setAccessible(true);
            f.setDouble(sl, norm);
        } catch (Throwable ignored) {
        }
        double shown = min + norm * (max - min);
        sl.setMessage(Text.literal(label + ": " + String.format("%.1f", shown)));
    }

    private static double round1(double v) { return Math.round(v * 10.0) / 10.0; }
    private static double round2(double v) { return Math.round(v * 100.0) / 100.0; }

    private Text physLabel() { return Text.literal("物理风场: " + (p.physicalWindEnabled ? "开 (科氏力)" : "关 (经验带)")); }
    private Text oreLabel() { return Text.literal("矿物地理富集: " + (p.oreGeoEnabled ? "开" : "关")); }
    private Text heightLabel() { return Text.literal("高度上限档位: Y=" + p.worldHeightTop); }
    private Text animLabel() { return Text.literal("界面动画: " + (GeoConfig.get().uiAnimationsEnabled ? "开" : "关")); }

    private SliderWidget makeSlider(int x, int y, int w, String label, double val, double min, double max, java.util.function.Consumer<Double> setter) {
        double norm = Math.max(0.0, Math.min(1.0, (val - min) / (max - min)));
        return new SliderWidget(x, y, w, 22, Text.literal(label + ": " + String.format("%.1f", val)), norm) {
            @Override protected void updateMessage() {
                double v = min + value * (max - min);
                setMessage(Text.literal(label + ": " + String.format("%.1f", v)));
            }
            @Override protected void applyValue() {
                setter.accept(min + value * (max - min));
                previewDirty = true;
            }
        };
    }

    private void applyAndClose(boolean save) {
        if (save) {
            GeoClientState.editingForNewWorld = GeoWorldParams.readNbt(p.toNbt());
            String s = worldSeedInput.getText().trim();
            if (!s.isEmpty()) {
                try { GeoClientState.editingForNewWorld.worldSeed = Long.parseLong(s); } catch (NumberFormatException ignored) {}
            }
            GeoConfig cfg = GeoConfig.get();
            cfg.cycleL = p.cycleL; cfg.spawnLatDeg = p.spawnLatDeg; cfg.yearDays = p.yearDays;
            cfg.obliquityDeg = p.obliquityDeg; cfg.worldHeightTop = p.worldHeightTop;
            cfg.physicalWindEnabled = p.physicalWindEnabled; cfg.oreGeoEnabled = p.oreGeoEnabled;
            cfg.save();
        }
        if (client != null) client.setScreen(parent);
    }

    private long seedForPreview() {
        String s = worldSeedInput.getText().trim();
        if (s.isEmpty()) return 12345L;
        try { return Long.parseLong(s); } catch (NumberFormatException e) { return s.hashCode(); }
    }

    private void drawPreview(DrawContext ctx, int px, int py, int pw, int ph) {
        if (previewDirty) {
            previewDirty = false;
            PreviewClimateMap.render(previewColors, p.cycleL, seedForPreview(), p.landFraction);
        }
        ctx.fill(px - 2, py - 2, px + pw + 2, py + ph + 2, 0xFF4E5666);
        int cols = PreviewClimateMap.W, rows = PreviewClimateMap.H;
        for (int r = 0; r < rows; r++) {
            int y0 = py + (r * ph) / rows, y1 = py + ((r + 1) * ph) / rows;
            if (y1 <= y0) y1 = y0 + 1;
            for (int c = 0; c < cols; c++) {
                int x0 = px + (c * pw) / cols, x1 = px + ((c + 1) * pw) / cols;
                ctx.fill(x0, y0, Math.max(x0 + 1, x1), y1, previewColors[r * cols + c]);
            }
        }
        int eqY = py + (int) (PreviewClimateMap.latitudeToRow(0.0) * ph / rows);
        ctx.drawHorizontalLine(px, px + pw, eqY, 0x80FFFFFF);
        int sy = py + (int) (PreviewClimateMap.latitudeToRow(p.spawnLatDeg) * ph / rows);
        ctx.drawHorizontalLine(px, px + pw, sy, 0xFFFFFF00);
        // 维度方向坐标轴标签（画在画布外侧/内角）
        ctx.drawText(textRenderer, "+85°N 北", px + 3, py + 3, 0xFF1B2A3A, false);
        ctx.drawText(textRenderer, "-60°S 南", px + 3, py + ph - 12, 0xFFFFFFFF, true);
    }

    private void drawLegend(DrawContext ctx, int x, int y, int maxW) {
        int[] colors = {PreviewClimateMap.C_ICE, PreviewClimateMap.C_TAIGA, PreviewClimateMap.C_FOREST,
                PreviewClimateMap.C_PLAINS, PreviewClimateMap.C_SAVANNA, PreviewClimateMap.C_DESERT,
                PreviewClimateMap.C_JUNGLE, PreviewClimateMap.C_OCEAN};
        String[] labels = {"冰原", "针叶林", "森林", "草原", "干草", "荒漠", "雨林", "海洋"};
        int cx = x, cy = y;
        for (int i = 0; i < labels.length; i++) {
            int iw = 12 + textRenderer.getWidth(labels[i]) + 10;
            if (cx + iw > x + maxW) { cx = x; cy += 14; }
            ctx.fill(cx, cy + 2, cx + 10, cy + 11, colors[i]);
            ctx.drawText(textRenderer, labels[i], cx + 12, cy + 2, 0xFFEAEFF7, false);
            cx += iw;
        }
    }

    private void drawCard(DrawContext ctx, int x, int y, int w, int h, String title) {
        ctx.fill(x, y, x + w, y + h, 0xFF22262E);
        ctx.fill(x, y, x + w, y + 1, 0xFF3A4250);
        ctx.drawTextWithShadow(textRenderer, title, x + 12, y + 9, 0xFFB8C8E8);
        ctx.drawHorizontalLine(x, x + w, y + 22, 0xFF323846);
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        ctx.fill(0, 0, width, height, 0xFF15171B);

        float slideY = 0.0f;
        if (GeoConfig.get().uiAnimationsEnabled) {
            float t = Math.min(1.0f, Math.max(0.0f, (System.currentTimeMillis() - renderOpenMs) / 200.0f));
            slideY = (1.0f - t) * 18.0f;
        }

        ctx.getMatrices().push();
        ctx.getMatrices().translate(0, slideY, 0);

        if (wideLayout) {
            int titleY = panelTop + 10;
            ctx.drawCenteredTextWithShadow(textRenderer, "地理世界参数设置  ·  Geographic World", width / 2, titleY, 0xFFFFFFFF);
            ctx.drawCenteredTextWithShadow(textRenderer, "创建世界时将锁定至存档 NBT，进档后核心尺度不再改变", width / 2, titleY + 15, 0xFF9BA6BA);

            int gap = 12;
            int col1W = 256, col2W = 208;
            int col3W = panelWidth - gap * 4 - col1W - col2W;
            int cardTop = panelTop + 52;
            int cardH = panelHeight - 52 - 62;
            drawCard(ctx, panelLeft + gap, cardTop, col1W, cardH, "尺度与天文参数");
            drawCard(ctx, panelLeft + gap * 2 + col1W, cardTop, col2W, cardH, "物理机制与预设档位");
            drawCard(ctx, panelLeft + gap * 3 + col1W + col2W, cardTop, col3W, cardH, "自然带分布预览（上北下南）");

            drawPreview(ctx, previewX, previewY, previewW, previewH);
            drawLegend(ctx, previewX, previewY + previewH + 8, previewW + 12);
            String info = String.format("出生点：%.1f°%s  |  一年 %.0f 天", Math.abs(p.spawnLatDeg), p.spawnLatDeg >= 0 ? "N" : "S", p.yearDays);
            ctx.drawTextWithShadow(textRenderer, info, previewX, previewY + previewH + 40, 0xFFFFE066);

            ctx.drawCenteredTextWithShadow(textRenderer, "说明：蓝色虚线类浅蓝为大陆架浅海、深蓝为深海；白色虚线为 0° 赤道，黄线为出生纬度。",
                    width / 2, panelTop + panelHeight - 56, 0xFF8E99AC);
        } else {
            ctx.drawCenteredTextWithShadow(textRenderer, "地理世界参数设置", width / 2, 20, 0xFFFFFFFF);
            drawPreview(ctx, previewX, previewY, previewW, previewH);
            ctx.drawTextWithShadow(textRenderer, "黄线=出生 " + String.format("%.1f°", p.spawnLatDeg), 14, height - 56, 0xFFE8E07A);
        }

        for (Element el : this.children()) {
            if (el instanceof Drawable d) d.render(ctx, mouseX, mouseY, delta);
        }
        ctx.getMatrices().pop();
    }

    @Override
    public void close() { applyAndClose(false); }

    public static class AnimButton extends ButtonWidget {
        private long pressedAt = 0;
        protected AnimButton(int x, int y, int w, int h, Text msg, PressAction action) {
            super(x, y, w, h, msg, action, DEFAULT_NARRATION_SUPPLIER);
        }
        public static AnimButton of(int x, int y, int w, int h, Text msg, PressAction action) {
            return new AnimButton(x, y, w, h, msg, action);
        }
        @Override
        public void onClick(double mouseX, double mouseY) {
            if (GeoConfig.get().uiAnimationsEnabled) pressedAt = System.currentTimeMillis();
            super.onClick(mouseX, mouseY);
        }
        @Override
        public void renderButton(DrawContext ctx, int mouseX, int mouseY, float delta) {
            super.renderButton(ctx, mouseX, mouseY, delta);
            if (GeoConfig.get().uiAnimationsEnabled && pressedAt > 0 && System.currentTimeMillis() - pressedAt < 180) {
                ctx.fill(getX() + 2, getY() + 2, getX() + getWidth() - 2, getY() + getHeight() - 2, 0x663B82F6);
            }
        }
    }
}
