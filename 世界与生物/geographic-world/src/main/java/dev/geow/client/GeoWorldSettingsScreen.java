package dev.geow.client;

import dev.geow.GeoConfig;
import dev.geow.geo.PreviewClimateMap;
import dev.geow.world.GeoWorldParams;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.Element;
import net.minecraft.client.gui.Drawable;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.SliderWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;

/**
 * 开档前「地理世界设置」界面（重排版 0.3.2）。
 * - 不透明实色整页浮层；动画可在本页直接一键开关（开关关闭立即取消滑入与点击反馈）；
 * - 自然带预览严格「上北下南」：顶部 +85°N 北极冰原 → 中部偏北 23.5°N 副热带荒漠 → 0° 赤道雨林 → 底部 -60°S，并附图例；
 * - 「套用推荐均衡预设」就地刷新所有滑块与按钮，不销毁重建界面。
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
    private ButtonWidget btnPhys, btnOre, btnAnim, btnPreset;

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

        // 紧凑布局：适配手机横屏高度（避免高斯模糊与挤压）
        int topY = 50;
        int rowGap = 27;
        int lx = Math.max(14, width / 2 - 250);
        int sliderW = Math.min(200, Math.max(140, width / 2 - lx - 20));

        sCycle = addDrawableChild(makeSlider(lx, topY, sliderW, "纬度周期L", p.cycleL, 120000, 240000, v -> { p.cycleL = Math.round(v); previewDirty = true; }));
        sLat   = addDrawableChild(makeSlider(lx, topY + rowGap, sliderW, "出生纬度", p.spawnLatDeg, -45.0, 45.0, v -> { p.spawnLatDeg = round1(v); previewDirty = true; }));
        sYear  = addDrawableChild(makeSlider(lx, topY + rowGap * 2, sliderW, "一年天数", p.yearDays, 48.0, 192.0, v -> { p.yearDays = Math.round(v); previewDirty = true; }));
        sObliq = addDrawableChild(makeSlider(lx, topY + rowGap * 3, sliderW, "黄赤交角ε", p.obliquityDeg, 0.0, 40.0, v -> { p.obliquityDeg = round2(v); previewDirty = true; }));
        sPlate = addDrawableChild(makeSlider(lx, topY + rowGap * 4, sliderW, "山系强度", p.plateStrength, 0.4, 1.8, v -> { p.plateStrength = round2(v); previewDirty = true; }));

        // 种子输入框（加大提示文字）
        int seedY = topY + rowGap * 5 + 2;
        worldSeedInput = new TextFieldWidget(textRenderer, lx, seedY, sliderW, 20, Text.literal("世界种子(可留空随机)"));
        worldSeedInput.setMaxLength(32);
        worldSeedInput.setPlaceholder(Text.literal("种子(留空随机)"));
        worldSeedInput.setText(p.worldSeed == 0L ? "" : Long.toString(p.worldSeed));
        worldSeedInput.setChangedListener(s -> previewDirty = true);
        addDrawableChild(worldSeedInput);

        // 右侧开关列
        int rx = Math.min(width - 205, Math.max(lx + sliderW + 14, width / 2 - 20));
        btnPhys = addDrawableChild(AnimButton.of(rx, topY, 195, 21, physLabel(), b -> {
            p.physicalWindEnabled = !p.physicalWindEnabled;
            b.setMessage(physLabel());
        }));
        btnOre = addDrawableChild(AnimButton.of(rx, topY + 25, 195, 21, oreLabel(), b -> {
            p.oreGeoEnabled = !p.oreGeoEnabled;
            b.setMessage(oreLabel());
        }));
        btnPreset = addDrawableChild(AnimButton.of(rx, topY + 50, 195, 21, Text.literal("一键套用均衡推荐参数"), b -> {
            applyRecommendedPreset();
        }));
        btnAnim = addDrawableChild(AnimButton.of(rx, topY + 75, 195, 21, animLabel(), b -> {
            GeoConfig.get().uiAnimationsEnabled = !GeoConfig.get().uiAnimationsEnabled;
            GeoConfig.get().save();
            renderOpenMs = System.currentTimeMillis(); // 重开界面也不误触
            b.setMessage(animLabel());
        }));

        // 底部按钮：贴底 8px，避免被手机虚拟键挡住（上移 24px 避开 FCL 底部虚拟键盘行）
        int by = height - 36;
        addDrawableChild(AnimButton.of(width / 2 - 170, by, 158, 24, Text.literal("保存并返回"), b -> applyAndClose(true)));
        addDrawableChild(AnimButton.of(width / 2 + 12, by, 158, 24, Text.literal("放弃更改"), b -> applyAndClose(false)));
    }

    private void applyRecommendedPreset() {
        p.cycleL = 180000.0;
        p.spawnLatDeg = 40.0;
        p.yearDays = 96.0;
        p.obliquityDeg = 23.44;
        p.plateStrength = 1.0;
        p.landFraction = 0.45;
        p.worldHeightTop = 576;
        p.physicalWindEnabled = true;
        refreshSlidersInPlace();
    }

    private void refreshSlidersInPlace() {
        setSliderNorm(sCycle, p.cycleL, 120000, 240000, "纬度周期L");
        setSliderNorm(sLat, p.spawnLatDeg, -45.0, 45.0, "出生纬度");
        setSliderNorm(sYear, p.yearDays, 48.0, 192.0, "一年天数");
        setSliderNorm(sObliq, p.obliquityDeg, 0.0, 40.0, "黄赤交角ε");
        setSliderNorm(sPlate, p.plateStrength, 0.4, 1.8, "山系强度");
        btnPhys.setMessage(physLabel());
        btnOre.setMessage(oreLabel());
        btnAnim.setMessage(animLabel());
        previewDirty = true;
    }

    private void setSliderNorm(SliderWidget sl, double val, double min, double max, String label) {
        if (sl == null) return;
        double norm = (val - min) / (max - min);
        try {
            java.lang.reflect.Field f = SliderWidget.class.getDeclaredField("value");
            f.setAccessible(true);
            f.setDouble(sl, Math.max(0.0, Math.min(1.0, norm)));
        } catch (Throwable ignored) {
        }
        double shown = min + Math.max(0.0, Math.min(1.0, norm)) * (max - min);
        sl.setMessage(Text.literal(label + ": " + String.format("%.1f", shown)));
    }

    private static double round1(double v) { return Math.round(v * 10.0) / 10.0; }
    private static double round2(double v) { return Math.round(v * 100.0) / 100.0; }

    private Text physLabel() { return Text.literal("物理风场: " + (p.physicalWindEnabled ? "开(科氏力)" : "关(经验带)")); }
    private Text oreLabel() { return Text.literal("矿物地理富集: " + (p.oreGeoEnabled ? "开" : "关")); }
    private Text animLabel() { return Text.literal("界面动画: " + (GeoConfig.get().uiAnimationsEnabled ? "开" : "关")); }

    private SliderWidget makeSlider(int x, int y, int w, String label, double val, double min, double max, java.util.function.Consumer<Double> setter) {
        double norm = Math.max(0.0, Math.min(1.0, (val - min) / (max - min)));
        return new SliderWidget(x, y, w, 21, Text.literal(label + ": " + String.format("%.1f", val)), norm) {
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
        ctx.fill(px - 2, py - 2, px + pw + 2, py + ph + 2, 0xFF4A505C);
        int cols = PreviewClimateMap.W, rows = PreviewClimateMap.H;
        for (int r = 0; r < rows; r++) {
            int y0 = py + (r * ph) / rows, y1 = py + ((r + 1) * ph) / rows;
            if (y1 <= y0) y1 = y0 + 1;
            for (int c = 0; c < cols; c++) {
                int x0 = px + (c * pw) / cols, x1 = px + ((c + 1) * pw) / cols;
                ctx.fill(x0, y0, Math.max(x0 + 1, x1), y1, previewColors[r * cols + c]);
            }
        }
        // 赤道细白虚线（0° 线）便于辨认上下北南
        int eqY = py + (int) (PreviewClimateMap.latitudeToRow(0.0) * ph / rows);
        ctx.drawHorizontalLine(px, px + pw, eqY, 0x66FFFFFF);
        // 出生点纬度亮黄实线
        double spawnRow = PreviewClimateMap.latitudeToRow(p.spawnLatDeg);
        if (spawnRow >= 0 && spawnRow < rows) {
            int sy = py + (int) (spawnRow * ph / rows);
            ctx.drawHorizontalLine(px, px + pw, sy, 0xFFFFFF00);
        }
        // 纬度刻度标签：顶部北、底部南、中间赤道
        ctx.drawText(textRenderer, "+85°N", px + 2, py + 2, 0xFF203040, false);
        ctx.drawText(textRenderer, "0°赤道", px + 2, eqY - 10, 0xFFFFFFFF, true);
        ctx.drawText(textRenderer, "-60°S", px + 2, py + ph - 11, 0xFFFFFFFF, true);
    }

    private void drawLegend(DrawContext ctx, int x, int y, int maxW) {
        String[][] leg = {
            {"冰原/雪", String.format("0x%08X", PreviewClimateMap.C_ICE).equals("") ? "" : null}
        };
        int[][] items = {
            {PreviewClimateMap.C_ICE},
            {PreviewClimateMap.C_TAIGA},
            {PreviewClimateMap.C_FOREST},
            {PreviewClimateMap.C_PLAINS},
            {PreviewClimateMap.C_DESERT},
            {PreviewClimateMap.C_JUNGLE},
            {PreviewClimateMap.C_OCEAN}
        };
        String[] labels = {"冰原", "针叶林", "森林", "草原", "荒漠", "雨林", "海洋"};
        int cx = x, cy = y;
        for (int i = 0; i < labels.length; i++) {
            int itemW = 12 + textRenderer.getWidth(labels[i]) + 8;
            if (cx + itemW > x + maxW) { cx = x; cy += 12; }
            ctx.fill(cx, cy + 2, cx + 9, cy + 11, items[i][0]);
            ctx.drawText(textRenderer, labels[i], cx + 11, cy + 2, 0xFFEAEFF7, false);
            cx += itemW;
        }
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        ctx.fill(0, 0, width, height, 0xFF17191D);

        float slideY = 0.0f;
        if (GeoConfig.get().uiAnimationsEnabled) {
            float t = Math.min(1.0f, Math.max(0.0f, (System.currentTimeMillis() - renderOpenMs) / 220.0f));
            slideY = (1.0f - t) * 22.0f;
        }

        ctx.getMatrices().push();
        ctx.getMatrices().translate(0, slideY, 0);

        ctx.drawCenteredTextWithShadow(textRenderer, "地理世界参数设置（写入存档后锁定）", width / 2, 24, 0xFFFFFFFF);
        ctx.drawTextWithShadow(textRenderer, "黄色线=出生纬度 " + String.format("%.1f°", p.spawnLatDeg) + "（上北下南）", 16, height - 56, 0xFFE8E07A);

        // 右侧预览图放在右侧空白区域（避开右侧按钮列），若屏幕窄则缩放至右上角
        int pw = Math.min(170, Math.max(110, width - (width / 2 + 175) - 12));
        int ph = (int) (pw * 84.0 / 144.0);
        int px = Math.min(width - pw - 8, Math.max(width / 2 + 175, 10));
        int py = 50;
        // 避免与按钮重叠：把预览图放在整个右侧按钮列下方
        int rightColBottom = 50 + 100;
        py = Math.max(py, rightColBottom + 18);
        // 若空间不足以放下预览+图例，则放到左上角上方或缩小尺寸
        if (py + ph + 32 > height - 62) {
            pw = Math.min(150, Math.max(100, width / 3));
            ph = (int) (pw * 84.0 / 144.0);
            px = width - pw - 10;
            py = 48;
            // 如果仍与按钮重叠，放到按钮右边或隐藏为紧凑小图
            if (px < width / 2 + 175) {
                pw = 110; ph = 64; px = width - pw - 8; py = 48;
            }
        }
        ctx.drawTextWithShadow(textRenderer, "自然带预览(上北下南)", px, py - 13, 0xFFD8DEE9);
        drawPreview(ctx, px, py, pw, ph);
        drawLegend(ctx, px, py + ph + 5, pw);

        // 渲染控件（不调用 Screen.render 默认半透明 dirt 背景）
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
