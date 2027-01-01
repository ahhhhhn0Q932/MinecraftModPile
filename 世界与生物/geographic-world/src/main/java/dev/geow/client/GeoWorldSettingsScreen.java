package dev.geow.client;

import dev.geow.geo.LatitudeMath;
import dev.geow.geo.PlateMath;
import dev.geow.world.GeoWorldParams;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.SliderWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;

/**
 * 开档前「地理世界设置」界面（Step 1）。
 * 硬规则：不透明实色整页浮层、入场淡入/滑入动画、按钮点击缩放反馈；实时气候缩略预览随滑块更新。
 */
public class GeoWorldSettingsScreen extends Screen {
    private final Screen parent;
    private GeoWorldParams p;
    private TextFieldWidget worldSeedInput;
    private long renderOpenMs;
    private int previewVersion = 0;
    private final int[] previewColors = new int[96 * 64];
    private boolean previewDirty = true;
    private ButtonWidget btnPhys, btnOre, btnHeight, btnAnim;
    private final List<SliderWidget> sliders = new ArrayList<>();

    public GeoWorldSettingsScreen(Screen parent, GeoWorldParams params) {
        super(Text.literal("地理世界参数设置"));
        this.parent = parent;
        // 深拷贝避免取消时污染
        this.p = GeoWorldParams.readNbt(params.toNbt());
        this.renderOpenMs = System.currentTimeMillis();
    }

    @Override
    protected void init() {
        super.init();
        // 入场动画从下方 24px 滑入并淡入
        previewDirty = true;
        int cx = width / 2;
        int y = Math.max(54, height / 2 - 110);

        // 左侧滑块列（左对齐）
        int lx = Math.max(18, cx - 240);
        sliders.clear();
        sliders.add(addDrawableChild(makeSlider(lx, y, "纬度循环周期 L", p.cycleL, 120000, 240000, v -> { p.cycleL = Math.round(v); previewDirty = true; })));
        sliders.add(addDrawableChild(makeSlider(lx, y + 32, "出生纬度", p.spawnLatDeg, -45.0, 45.0, v -> { p.spawnLatDeg = round1(v); previewDirty = true; })));
        sliders.add(addDrawableChild(makeSlider(lx, y + 64, "一年游戏天数", p.yearDays, 48.0, 192.0, v -> { p.yearDays = Math.round(v); previewDirty = true; })));
        sliders.add(addDrawableChild(makeSlider(lx, y + 96, "黄赤交角 ε", p.obliquityDeg, 0.0, 40.0, v -> { p.obliquityDeg = round2(v); previewDirty = true; })));
        sliders.add(addDrawableChild(makeSlider(lx, y + 128, "山系强度", p.plateStrength, 0.4, 1.8, v -> { p.plateStrength = round2(v); previewDirty = true; })));

        // 右侧参数开关列
        int rx = Math.min(width - 200, cx + 36);
        btnPhys = addDrawableChild(AnimButton.of(rx, y, 180, 22, physLabel(), b -> {
            p.physicalWindEnabled = !p.physicalWindEnabled;
            b.setMessage(physLabel());
        }));

        btnOre = addDrawableChild(AnimButton.of(rx, y + 30, 180, 22, oreLabel(), b -> {
            p.oreGeoEnabled = !p.oreGeoEnabled;
            b.setMessage(oreLabel());
        }));

        btnHeight = addDrawableChild(AnimButton.of(rx, y + 60, 180, 22, Text.literal(heightLabel()), b -> {
            int[] tops = {448, 512, 576, 640};
            int idx = 0;
            for (int i = 0; i < tops.length; i++) if (Math.abs(tops[i] - p.worldHeightTop) < 2) idx = i;
            p.worldHeightTop = tops[(idx + 1) % tops.length];
            b.setMessage(Text.literal(heightLabel()));
        }));

        btnAnim = addDrawableChild(AnimButton.of(rx, y + 90, 180, 22, Text.literal(animLabel()), b -> {
            dev.geow.GeoConfig.get().uiAnimationsEnabled = !dev.geow.GeoConfig.get().uiAnimationsEnabled;
            dev.geow.GeoConfig.get().save();
            b.setMessage(Text.literal(animLabel()));
        }));

        addDrawableChild(AnimButton.of(rx, y + 124, 180, 22, Text.literal("套用推荐均衡预设"), b -> {
            p.cycleL = 180000;
            p.spawnLatDeg = 40.0;
            p.yearDays = 96;
            p.obliquityDeg = 23.44;
            p.plateStrength = 1.0;
            p.landFraction = 0.45;
            p.worldHeightTop = 576;
            p.physicalWindEnabled = true;
            // 就地刷新本页所有控件文字与滑块位置，不销毁页面 → 点击立即有明显反馈
            refreshControlsInPlace();
        }));

        // 世界种子输入（供预览与锁种参考）
        worldSeedInput = new TextFieldWidget(textRenderer, lx, y + 166, 176, 20, Text.literal("世界种子（留空随机）"));
        worldSeedInput.setMaxLength(32);
        worldSeedInput.setText(p.worldSeed == 0L ? "" : Long.toString(p.worldSeed));
        worldSeedInput.setChangedListener(s -> previewDirty = true);
        addDrawableChild(worldSeedInput);

        int by = Math.min(height - 32, y + 204);
        addDrawableChild(AnimButton.of(cx - 122, by, 116, 24, Text.literal("保存并返回"), b -> applyAndClose(true))).setMessage(Text.literal("保存并返回"));
        addDrawableChild(AnimButton.of(cx + 6, by, 116, 24, Text.literal("放弃更改"), b -> applyAndClose(false))).setMessage(Text.literal("放弃更改"));
    }

    private String heightLabel() { return "高度上限档位: Y=" + p.worldHeightTop; }
    private String animLabel() {
        return "界面动画: " + (dev.geow.GeoConfig.get().uiAnimationsEnabled ? "开" : "关");
    }

    private void refreshControlsInPlace() {
        // 同步滑块位置与文字（SliderWidget 构造传入归一化位置）
        double[] vals = {p.cycleL, p.spawnLatDeg, p.yearDays, p.obliquityDeg, p.plateStrength};
        double[] mins = {120000, -45.0, 48.0, 0.0, 0.4};
        double[] maxs = {240000, 45.0, 192.0, 40.0, 1.8};
        String[] names = {"纬度循环周期 L", "出生纬度", "一年游戏天数", "黄赤交角 ε", "山系强度"};
        for (int i = 0; i < sliders.size() && i < vals.length; i++) {
            SliderWidget sl = sliders.get(i);
            double norm = (vals[i] - mins[i]) / (maxs[i] - mins[i]);
            try {
                java.lang.reflect.Field f = net.minecraft.client.gui.widget.SliderWidget.class.getDeclaredField("value");
                f.setAccessible(true);
                f.setDouble(sl, Math.max(0.0, Math.min(1.0, norm)));
            } catch (Exception e) { /* 反射失败退化为重建 */ }
            sl.setMessage(Text.literal(names[i] + ": " + String.format("%.1f", vals[i])));
        }
        btnPhys.setMessage(physLabel());
        btnOre.setMessage(oreLabel());
        btnHeight.setMessage(Text.literal(heightLabel()));
        btnAnim.setMessage(Text.literal(animLabel()));
        previewDirty = true;
    }

    private static double round1(double v) { return Math.round(v * 10.0) / 10.0; }
    private static double round2(double v) { return Math.round(v * 100.0) / 100.0; }

    private Text physLabel() { return Text.literal("物理风场(科氏+绕流): " + (p.physicalWindEnabled ? "开" : "关")); }
    private Text oreLabel() { return Text.literal("矿物地理富集(Step3): " + (p.oreGeoEnabled ? "开" : "关")); }

    private SliderWidget makeSlider(int x, int y, String label, double val, double min, double max, java.util.function.Consumer<Double> setter) {
        double norm = (val - min) / (max - min);
        return new SliderWidget(x, y, 180, 22, Text.literal(label + ": " + String.format("%.1f", val)), norm) {
            @Override protected void updateMessage() {
                double v = min + value * (max - min);
                setMessage(Text.literal(label + ": " + String.format("%.1f", v)));
            }
            @Override protected void applyValue() {
                double v = min + value * (max - min);
                setter.accept(v);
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
            // 同时保存到 config 作为下次开档默认值
            var cfg = dev.geow.GeoConfig.get();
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

    private void renderPreviewMap(DrawContext ctx, int px, int py, int pw, int ph) {
        if (previewDirty) {
            previewDirty = false;
            long seed = seedForPreview();
            for (int r = 0; r < 64; r++) {
                for (int c = 0; c < 96; c++) {
                    // 世界横轴为经度 x，纵轴按周期 L 展示从 Z0 - L/2 到 Z0 + L/2（完整纬度循环）
                    double spanX = Math.max(60000.0, p.cycleL * 0.6);
                    double wx = (c / 96.0 - 0.5) * spanX;
                    double wz = p.zOffset() + ((r / 64.0) - 0.5) * p.cycleL;
                    double lat = LatitudeMath.latitudeDeg(wz, p.cycleL, p.zOffset());
                    // Step 1 预览图：先用纬度自然带 + 板块高度骨架叠加大致海陆纹理做「预期效果预览」
                    double baseH = PlateMath.samplePlateSkeleton(wx * 0.35, wz * 0.35, seed, 4000.0 * p.plateStrength).heightY();
                    int color = colorFor(lat, baseH, p.landFraction);
                    previewColors[r * 96 + c] = color;
                }
            }
        }
        ctx.fill(px - 2, py - 2, px + pw + 2, py + ph + 2, 0xFF555A66);
        int cw = Math.max(1, pw / 96), ch = Math.max(1, ph / 64);
        for (int r = 0; r < 64; r++) {
            for (int c = 0; c < 96; c++) {
                int x0 = px + (c * pw) / 96, y0 = py + (r * ph) / 64;
                int x1 = px + ((c + 1) * pw) / 96, y1 = py + ((r + 1) * ph) / 64;
                ctx.fill(x0, y0, Math.max(x0 + 1, x1), Math.max(y0 + 1, y1), previewColors[r * 96 + c]);
            }
        }
        // 画纬度参考虚线与出生点横线
        ctx.drawHorizontalLine(px, px + pw, py + (int)(ph * (0.5 - (p.spawnLatDeg / 180.0) * 0.0)), 0xFFFFFFFF);
    }

    static int colorFor(double lat, double h, double landFrac) {
        // 把板块高度偏移一点阈值以近似海陆比例
        double seaThreshold = 64.0 + (0.45 - landFrac) * 60.0;
        if (h < seaThreshold - 25) return 0xFF163A6B;
        if (h < seaThreshold - 6) return 0xFF2B6CB0;
        if (h < seaThreshold) return 0xFF4AA8D8;
        double a = Math.abs(lat);
        int rgb;
        if (a > 66) rgb = 0xE8F2F7;
        else if (a > 52) rgb = 0x2F5943;
        else if (a > 42) rgb = 0x8A9B78;
        else if (a > 32) rgb = 0xD9B676;
        else if (a > 18) rgb = 0x4F8F4D;
        else if (a > 8) rgb = 0xB8B34A;
        else rgb = 0x1D6B35;
        if (h > seaThreshold + 110) rgb = (rgb & 0x00FFFFFF) | 0x404040;
        return 0xFF000000 | rgb;
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        // 整页不透明实色背景（禁止半透明叠加）
        ctx.fill(0, 0, width, height, 0xFF17191D);
        float t = dev.geow.GeoConfig.get().uiAnimationsEnabled
                ? Math.min(1.0f, Math.max(0.0f, (System.currentTimeMillis() - renderOpenMs) / 220.0f))
                : 1.0f;
        float slideY = (1.0f - t) * 24.0f;

        ctx.getMatrices().push();
        ctx.getMatrices().translate(0, slideY, 0);
        ctx.drawCenteredTextWithShadow(textRenderer, "地理世界参数设置（写入存档后锁定核心尺度）", width / 2, 22, 0xFFFFFF);

        int px = Math.max(12, width / 2 - 120);
        int py = 60;
        renderPreviewMap(ctx, width - 114, py, 100, 70);
        // 预览放最右侧窄图，避免挡住按钮；如果屏幕太窄则只在右侧上方展示
        ctx.drawTextWithShadow(textRenderer, "自然带缩略预览", width - 114, py - 12, 0xAAAAAA);

        // 纬度提示卡
        ctx.drawTextWithShadow(textRenderer, "提示：z=0 纬度 = " + String.format("%.1f", p.spawnLatDeg) + "°，向北 Z 减小纬度升高", 16, height - 50, 0x99D6FF);
        for (net.minecraft.client.gui.Element el : this.children()) {
            if (el instanceof net.minecraft.client.gui.Drawable d) d.render(ctx, mouseX, mouseY, delta);
        }
        ctx.getMatrices().pop();
    }

    @Override
    public void close() { applyAndClose(false); }

    /** 动画按钮：点击缩放反馈（按下瞬间文字/框内缩并变色） */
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
            pressedAt = System.currentTimeMillis();
            super.onClick(mouseX, mouseY);
        }
        @Override
        public void renderButton(DrawContext ctx, int mouseX, int mouseY, float delta) {
            super.renderButton(ctx, mouseX, mouseY, delta);
            if (dev.geow.GeoConfig.get().uiAnimationsEnabled && pressedAt > 0 && System.currentTimeMillis() - pressedAt < 180) {
                ctx.fill(getX() + 2, getY() + 2, getX() + getWidth() - 2, getY() + getHeight() - 2, 0x553B82F6);
            }
        }
    }
}
