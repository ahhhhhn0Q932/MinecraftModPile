package dev.oox.compat;

import dev.oox.OreOutlineXray;
import dev.oox.config.OoxConfig;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;

/**
 * HUD 自由拖动 + 自动吸附界面（在预览框内同样显示当前颜色亮度效果，方便调参对比）。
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
                        Text.literal("完成并保存"), b -> {
                            OreOutlineXray.config().save();
                            this.close();
                        })
                .dimensions(cx - 155, this.height - 32, 145, 22).build());
        this.addDrawableChild(net.minecraft.client.gui.widget.ButtonWidget.builder(
                        Text.literal("重置到左上"), b -> {
                            OreOutlineXray.config().hudPos = "TOP_LEFT";
                        })
                .dimensions(cx + 10, this.height - 32, 145, 22).build());
    }

    @Override
    public void close() {
        OreOutlineXray.config().save();
        this.client.setScreen(parent);
    }

    private int[] hudRect() {
        OoxConfig c = OreOutlineXray.config();
        int w = Math.min(this.width - 4, 230);
        int h = 26;
        int x, y;
        String pos = c.hudPos == null ? "TOP_LEFT" : c.hudPos;
        switch (pos) {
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
        if (mouseX >= r[0] - 4 && mouseX <= r[0] + r[2] + 4 && mouseY >= r[1] - 4 && mouseY <= r[1] + r[3] + 4) {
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
            int snap = 20;
            int nx = (int) Math.round(mouseX - offsetX);
            int ny = (int) Math.round(mouseY - offsetY);
            if (Math.abs(nx - 6) < snap) nx = 6;
            if (Math.abs((nx + r[2] / 2) - this.width / 2) < snap) nx = (this.width - r[2]) / 2;
            if (Math.abs((nx + r[2]) - (this.width - 6)) < snap) nx = this.width - r[2] - 6;
            if (Math.abs(ny - 6) < snap) ny = 6;
            if (Math.abs((ny + r[3] / 2) - this.height / 2) < snap) ny = (this.height - r[3]) / 2;
            if (Math.abs((ny + r[3]) - (this.height - 34)) < snap) ny = this.height - r[3] - 34;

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
        // 十字中线参考线
        ctx.fill(this.width / 2 - 1, 0, this.width / 2 + 1, this.height, 0x44FFFFFF);
        ctx.fill(0, this.height / 2 - 1, this.width, this.height / 2 + 1, 0x44FFFFFF);

        int[] r = hudRect();
        OoxConfig c = OreOutlineXray.config();
        if (c.hudBackground) {
            ctx.fill(r[0] - 2, r[1] - 2, r[0] + r[2] + 2, r[1] + r[3] + 2, 0xCC000000);
        }
        // 用当前亮度画预览色块，顺便能看到亮度调到多亮合适
        int cb = (int) (Math.max(0.1f, Math.min(1f, c.colorBrightness)) * 255);
        ctx.fill(r[0], r[1], r[0] + 40, r[1] + 4, 0xFF000000 | (cb << 16) | (cb << 8) | cb);
        ctx.drawTextWithShadow(this.textRenderer, Text.literal("OOX[开] 状态栏预览"), r[0], r[1] + 7, 0xFFFFFF);
        ctx.drawTextWithShadow(this.textRenderer, Text.literal("松手自动保存"), r[0], r[1] + 18, 0xAAAAAA);
        ctx.drawCenteredTextWithShadow(this.textRenderer,
                Text.literal("按住黑框拖到任意位置（靠近边缘/中线自动吸附）"), cx, 30, 0xFFFFFF);
    }
}
