package dev.oox.compat;

import dev.oox.OreOutlineXray;
import dev.oox.config.OoxConfig;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;

/**
 * HUD 自由拖动 + 自动吸附到屏幕边缘/中线界面。
 * 通过 /oox hudmove 或 ModMenu 设置里的按钮打开。
 */
public final class OoxHudMoveScreen extends Screen {

    private final Screen parent;
    private boolean dragging;
    private double offsetX;
    private double offsetY;

    public OoxHudMoveScreen(Screen parent) {
        super(Text.literal("拖动调整 HUD 位置"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        int cx = this.width / 2;
        this.addDrawableChild(net.minecraft.client.gui.widget.ButtonWidget.builder(
                        Text.literal("完成并保存"), b -> saveAndClose())
                .dimensions(cx - 150, this.height - 30, 140, 20).build());
        this.addDrawableChild(net.minecraft.client.gui.widget.ButtonWidget.builder(
                        Text.literal("重置到左上"), b -> {
                            OoxConfig c = OreOutlineXray.config();
                            c.hudPos = "TOP_LEFT";
                        })
                .dimensions(cx + 10, this.height - 30, 140, 20).build());
    }

    private void saveAndClose() {
        OoxConfig c = OreOutlineXray.config();
        c.save();
        this.close();
    }

    @Override
    public void close() {
        OreOutlineXray.config().save();
        this.client.setScreen(parent);
    }

    private int[] hudRect() {
        OoxConfig c = OreOutlineXray.config();
        String textW = "OOX[开] HYBRID | 扫描 52 | 预测 0 | 队列 286";
        int w = Math.min(this.width - 4, Math.max(this.textRenderer.getWidth(textW), 230));
        int h = 26;
        int x, y;
        switch (c.hudPos == null ? "TOP_LEFT" : c.hudPos) {
            case "BOTTOM_LEFT" -> { x = 6; y = this.height - h - 32; }
            case "TOP_RIGHT" -> { x = this.width - w - 6; y = 6; }
            case "BOTTOM_RIGHT" -> { x = this.width - w - 6; y = this.height - h - 32; }
            case "CENTER" -> { x = (this.width - w) / 2; y = (this.height - h) / 2; }
            case "CUSTOM" -> {
                x = Math.round(c.hudX * this.width);
                y = Math.round(c.hudY * this.height);
            }
            default -> { x = 6; y = 46; }
        }
        x = Math.max(0, Math.min(this.width - w, x));
        y = Math.max(0, Math.min(this.height - h, y));
        return new int[]{x, y, w, h};
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        int[] r = hudRect();
        if (mouseX >= r[0] && mouseX <= r[0] + r[2] && mouseY >= r[1] && mouseY <= r[1] + r[3]) {
            dragging = true;
            offsetX = mouseX - r[0];
            offsetY = mouseY - r[1];
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double deltaX, double deltaY) {
        if (dragging) {
            int[] r = hudRect();
            int snap = 18; // 吸附像素阈值
            int nx = (int) Math.round(mouseX - offsetX);
            int ny = (int) Math.round(mouseY - offsetY);
            // 边缘与中线吸附
            if (Math.abs(nx - 6) < snap) nx = 6;
            if (Math.abs((nx + r[2] / 2) - this.width / 2) < snap) nx = (this.width - r[2]) / 2;
            if (Math.abs((nx + r[2]) - (this.width - 6)) < snap) nx = this.width - r[2] - 6;
            if (Math.abs(ny - 6) < snap) ny = 6;
            if (Math.abs((ny + r[3] / 2) - this.height / 2) < snap) ny = (this.height - r[3]) / 2;
            if (Math.abs((ny + r[3]) - (this.height - 32)) < snap) ny = this.height - r[3] - 32;

            nx = Math.max(0, Math.min(this.width - r[2], nx));
            ny = Math.max(0, Math.min(this.height - r[3], ny));

            OoxConfig c = OreOutlineXray.config();
            c.hudPos = "CUSTOM";
            c.hudX = nx / (float) this.width;
            c.hudY = ny / (float) this.height;
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, deltaX, deltaY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (dragging) {
            dragging = false;
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        super.render(ctx, mouseX, mouseY, delta);
        int cx = this.width / 2;
        // 画参考十字辅助线
        ctx.fill(this.width / 2 - 1, 0, this.width / 2 + 1, this.height, 0x66FFFFFF);
        ctx.fill(0, this.height / 2 - 1, this.width, this.height / 2 + 1, 0x66FFFFFF);

        int[] r = hudRect();
        OoxConfig c = OreOutlineXray.config();
        ctx.fill(r[0] - 2, r[1] - 2, r[0] + r[2] + 2, r[1] + r[3] + 2, 0xAA000000);
        ctx.drawTextWithShadow(this.textRenderer, Text.literal("OOX[开] 这是状态栏预览"), r[0], r[1] + 2, 0x55FF55);
        ctx.drawTextWithShadow(this.textRenderer, Text.literal("拖到边缘/中线会自动吸附"), r[0], r[1] + 14, 0xB0FFB0);
        ctx.drawCenteredTextWithShadow(this.textRenderer,
                Text.literal("按住黑框拖动到任意位置（靠近边缘或屏幕中线会自动吸附）"), cx, 40, 0xFFFFFF);
    }
}
