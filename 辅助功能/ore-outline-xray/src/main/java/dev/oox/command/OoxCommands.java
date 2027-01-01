package dev.oox.command;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import dev.oox.OreOutlineXray;
import dev.oox.config.OoxConfig;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.text.Text;

/** 客户端命令 /oox：开关、模式、种子、半径、矿种等。 */
public final class OoxCommands {

    private OoxCommands() {}

    public static void register() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            dispatcher.register(ClientCommandManager.literal("oox")
                    .executes(ctx -> {
                        OoxConfig c = OreOutlineXray.config();
                        ctx.getSource().sendFeedback(Text.literal(
                                "[OOX] " + (c.enabled ? "开启" : "关闭")
                                        + " | 模式=" + c.mode
                                        + " | 种子=" + (c.manualSeed.isEmpty() ? "自动" : c.manualSeed)
                                        + " | 扫描半径=" + c.scanRadiusChunks
                                        + " | 预测半径=" + c.predictRadiusChunks
                                        + " | 显示半径=" + c.showRadiusChunks));
                        return 1;
                    })
                    .then(ClientCommandManager.literal("on").executes(ctx -> {
                        OreOutlineXray.setEnabled(true);
                        ctx.getSource().sendFeedback(Text.literal("[OOX] 已开启"));
                        return 1;
                    }))
                    .then(ClientCommandManager.literal("off").executes(ctx -> {
                        OreOutlineXray.setEnabled(false);
                        ctx.getSource().sendFeedback(Text.literal("[OOX] 已关闭"));
                        return 1;
                    }))
                    .then(ClientCommandManager.literal("toggle").executes(ctx -> {
                        OreOutlineXray.setEnabled(!OreOutlineXray.config().enabled);
                        ctx.getSource().sendFeedback(Text.literal("[OOX] " + (OreOutlineXray.config().enabled ? "已开启" : "已关闭")));
                        return 1;
                    }))
                    .then(ClientCommandManager.literal("mode")
                            .then(ClientCommandManager.argument("mode", StringArgumentType.word())
                                    .executes(ctx -> {
                                        String m = StringArgumentType.getString(ctx, "mode").toUpperCase();
                                        if (!m.equals("SCAN") && !m.equals("SEED") && !m.equals("HYBRID")) {
                                            ctx.getSource().sendError(Text.literal("[OOX] 模式只能是 SCAN / SEED / HYBRID"));
                                            return 0;
                                        }
                                        OoxConfig c = OreOutlineXray.config();
                                        c.mode = m;
                                        c.save();
                                        OreOutlineXray.onConfigChanged();
                                        ctx.getSource().sendFeedback(Text.literal("[OOX] 模式=" + m));
                                        return 1;
                                    })))
                    .then(ClientCommandManager.literal("seed")
                            .then(ClientCommandManager.argument("seed", StringArgumentType.word())
                                    .executes(ctx -> {
                                        String s = StringArgumentType.getString(ctx, "seed");
                                        OoxConfig c = OreOutlineXray.config();
                                        try {
                                            long v = Long.parseLong(s);
                                            c.manualSeed = Long.toString(v);
                                            c.save();
                                            OreOutlineXray.onConfigChanged();
                                            ctx.getSource().sendFeedback(Text.literal("[OOX] 已设置种子=" + v));
                                            return 1;
                                        } catch (NumberFormatException e) {
                                            ctx.getSource().sendError(Text.literal("[OOX] 种子必须是整数"));
                                            return 0;
                                        }
                                    }))
                            .then(ClientCommandManager.literal("clearseed").executes(ctx -> {
                                OoxConfig c = OreOutlineXray.config();
                                c.manualSeed = "";
                                c.save();
                                OreOutlineXray.onConfigChanged();
                                ctx.getSource().sendFeedback(Text.literal("[OOX] 已清除手动种子"));
                                return 1;
                            })))
                    .then(ClientCommandManager.literal("radius")
                            .then(ClientCommandManager.argument("n", IntegerArgumentType.integer(1, 16))
                                    .executes(ctx -> {
                                        int n = IntegerArgumentType.getInteger(ctx, "n");
                                        OoxConfig c = OreOutlineXray.config();
                                        c.showRadiusChunks = n;
                                        c.scanRadiusChunks = Math.min(c.scanRadiusChunks, n);
                                        c.predictRadiusChunks = Math.min(c.predictRadiusChunks, n);
                                        c.save();
                                        OreOutlineXray.onConfigChanged();
                                        ctx.getSource().sendFeedback(Text.literal("[OOX] 显示半径=" + n));
                                        return 1;
                                    })))
                    .then(ClientCommandManager.literal("fill")
                            .then(ClientCommandManager.argument("alpha", IntegerArgumentType.integer(0, 100))
                                    .executes(ctx -> {
                                        int a = IntegerArgumentType.getInteger(ctx, "alpha");
                                        OoxConfig c = OreOutlineXray.config();
                                        c.fillOpacity = a / 100f;
                                        c.save();
                                        OreOutlineXray.onConfigChanged();
                                        ctx.getSource().sendFeedback(Text.literal("[OOX] 填充透明度=" + a + "%"));
                                        return 1;
                                    })))
                    .then(ClientCommandManager.literal("rescan").executes(ctx -> {
                        OreOutlineXray.rescan();
                        ctx.getSource().sendFeedback(Text.literal("[OOX] 已触发重新扫描/预测"));
                        return 1;
                    }))
                    .then(ClientCommandManager.literal("config").executes(ctx -> {
                        net.minecraft.client.MinecraftClient mc = net.minecraft.client.MinecraftClient.getInstance();
                        if (net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("cloth-config2")) {
                            mc.setScreen(dev.oox.compat.OoxClothScreen.build(mc.currentScreen));
                        } else {
                            mc.setScreen(new dev.oox.compat.OoxFallbackScreen(mc.currentScreen));
                        }
                        return 1;
                    }))
                    .then(ClientCommandManager.literal("seedquery").executes(ctx -> {
                        net.minecraft.client.MinecraftClient mc = net.minecraft.client.MinecraftClient.getInstance();
                        if (mc.getNetworkHandler() != null) {
                            mc.getNetworkHandler().sendCommand("seed");
                            ctx.getSource().sendFeedback(Text.literal("[OOX] 已发送 /seed 查询，收到回复后将自动填入种子"));
                            return 1;
                        }
                        ctx.getSource().sendError(Text.literal("[OOX] 当前不在服务器/世界内"));
                        return 0;
                    }))
                    .then(ClientCommandManager.literal("clearworld").executes(ctx -> {
                        dev.oox.data.WorldDataStore.clearCurrent();
                        OreOutlineXray.rescan();
                        ctx.getSource().sendFeedback(Text.literal("[OOX] 已清除当前世界的历史扫描缓存（世界标识: " + dev.oox.data.WorldDataStore.currentKey() + "）"));
                        return 1;
                    }))
                    .then(ClientCommandManager.literal("hudmove").executes(ctx -> {
                        net.minecraft.client.MinecraftClient mc = net.minecraft.client.MinecraftClient.getInstance();
                        mc.setScreen(new dev.oox.compat.OoxHudMoveScreen(mc.currentScreen));
                        return 1;
                    }))
                    .then(ClientCommandManager.literal("style")
                            .then(ClientCommandManager.argument("name", StringArgumentType.word())
                                    .executes(ctx -> {
                                        String s = StringArgumentType.getString(ctx, "name").toLowerCase();
                                        OoxConfig c = OreOutlineXray.config();
                                        switch (s) {
                                            case "perblock", "block", "方块" -> c.outlineStyle = "PER_BLOCK";
                                            case "cluster", "c", "描边" -> c.outlineStyle = "CLUSTER";
                                            case "box", "vein", "外接" -> c.outlineStyle = "VEIN_BOX";
                                            case "point", "p", "点" -> c.outlineStyle = "POINT";
                                            default -> { ctx.getSource().sendError(Text.literal("[OOX] 样式: perblock / cluster / box / point")); return 0; }
                                        }
                                        c.save();
                                        OreOutlineXray.onConfigChanged();
                                        ctx.getSource().sendFeedback(Text.literal("[OOX] 样式=" + c.outlineStyle));
                                        return 1;
                                    })))
                    .then(ClientCommandManager.literal("render")
                            .then(ClientCommandManager.argument("mode", StringArgumentType.word())
                                    .executes(ctx -> {
                                        String m = StringArgumentType.getString(ctx, "mode").toUpperCase();
                                        if (!m.equals("BORDER") && !m.equals("FACE")) {
                                            ctx.getSource().sendError(Text.literal("[OOX] 渲染方式: border 或 face"));
                                            return 0;
                                        }
                                        OoxConfig c = OreOutlineXray.config();
                                        c.renderMode = m;
                                        c.save();
                                        OreOutlineXray.onConfigChanged();
                                        ctx.getSource().sendFeedback(Text.literal("[OOX] 边框/面=" + m));
                                        return 1;
                                    })))
                    .then(ClientCommandManager.literal("hudbg").executes(ctx -> {
                        OoxConfig c = OreOutlineXray.config();
                        c.hudBackground = !c.hudBackground;
                        c.save();
                        ctx.getSource().sendFeedback(Text.literal("[OOX] HUD 背景 " + (c.hudBackground ? "开" : "关")));
                        return 1;
                    }))
                    .then(ClientCommandManager.literal("hud").executes(ctx -> {
                        OoxConfig c = OreOutlineXray.config();
                        c.showHud = !c.showHud;
                        c.save();
                        ctx.getSource().sendFeedback(Text.literal("[OOX] HUD " + (c.showHud ? "开" : "关")));
                        return 1;
                    })));
        });
    }
}
