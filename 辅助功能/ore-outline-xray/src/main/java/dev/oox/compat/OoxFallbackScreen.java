package dev.oox.compat;

import dev.oox.OreOutlineXray;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

/**
 * 未安装 Cloth Config 时的回退设置屏：说明情况，提供直接开关按钮，
 * 其余设置仍可用 /oox 命令完成。
 */
public final class OoxFallbackScreen extends Screen {

    private final Screen parent;

    public OoxFallbackScreen(Screen parent) {
        super(Text.literal("矿石透视设置"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        int cx = this.width / 2;
        int y = this.height / 2 - 20;
        this.addDrawableChild(net.minecraft.client.gui.widget.ButtonWidget.builder(
                        Text.literal(OreOutlineXray.config().enabled ? "关闭透视" : "开启透视"),
                        b -> {
                            OreOutlineXray.setEnabled(!OreOutlineXray.config().enabled);
                            b.setMessage(Text.literal(OreOutlineXray.config().enabled ? "关闭透视" : "开启透视"));
                        })
                .dimensions(cx - 100, y, 200, 20).build());
        this.addDrawableChild(net.minecraft.client.gui.widget.ButtonWidget.builder(
                        Text.literal("完成"),
                        b -> this.close())
                .dimensions(cx - 100, y + 24, 200, 20).build());
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        super.render(ctx, mouseX, mouseY, delta);
        int cx = this.width / 2;
        ctx.drawCenteredTextWithShadow(this.textRenderer, this.title, cx, this.height / 2 - 70, 0xFFFFFF);
        ctx.drawCenteredTextWithShadow(this.textRenderer,
                Text.literal("完整图形设置需要安装 Cloth Config 模组").formatted(Formatting.GRAY),
                cx, this.height / 2 - 52, 0xFFFFFF);
        ctx.drawCenteredTextWithShadow(this.textRenderer,
                Text.literal("其余设置可用 /oox 命令调整（/oox help 查看）").formatted(Formatting.GRAY),
                cx, this.height / 2 - 40, 0xFFFFFF);
    }

    @Override
    public void close() {
        this.client.setScreen(parent);
    }
}
