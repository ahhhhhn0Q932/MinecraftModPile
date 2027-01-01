package dev.oox.compat;

import dev.oox.OreOutlineXray;
import dev.oox.config.OoxConfig;
import dev.oox.data.OreKind;
import java.util.Optional;
import me.shedaniel.clothconfig2.api.ConfigBuilder;
import me.shedaniel.clothconfig2.api.ConfigCategory;
import me.shedaniel.clothconfig2.api.ConfigEntryBuilder;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;

/**
 * 基于 Cloth Config 的可视化设置界面（ModMenu 「设置」按钮打开）。
 * 所有修改即时写回 OoxConfig 并保存；退出界面即生效（渲染层读取配置快照）。
 */
public final class OoxClothScreen {

    private OoxClothScreen() {}

    public static Screen build(Screen parent) {
        OoxConfig c = OreOutlineXray.config();
        final boolean[] openHudMove = {false};
        ConfigBuilder builder = ConfigBuilder.create()
                .setParentScreen(parent)
                .setTitle(Text.literal("矿石透视设置"))
                .setSavingRunnable(() -> {
                    c.save();
                    OreOutlineXray.onConfigChanged();
                    if (openHudMove[0]) {
                        openHudMove[0] = false;
                        net.minecraft.client.MinecraftClient.getInstance()
                                .setScreen(new OoxHudMoveScreen(parent));
                    }
                });

        ConfigEntryBuilder eb = builder.entryBuilder();

        // ---- 通用 ----
        ConfigCategory general = builder.getOrCreateCategory(Text.literal("通用"));
        general.addEntry(eb.startBooleanToggle(Text.literal("开启透视"), c.enabled)
                .setDefaultValue(false)
                .setTooltip(Text.literal("也可以按 V 键或 /oox toggle 切换"))
                .setSaveConsumer(v -> c.enabled = v)
                .build());
        general.addEntry(eb.startEnumSelector(Text.literal("搜索模式"), Mode.class, Mode.of(c.mode))
                .setDefaultValue(Mode.HYBRID)
                .setTooltip(Text.literal("SCAN=扫描已加载区块  SEED=种子预测  HYBRID=混合"))
                .setSaveConsumer(v -> c.mode = v.name())
                .build());
        general.addEntry(eb.startBooleanToggle(Text.literal("显示 HUD"), c.showHud)
                .setDefaultValue(true)
                .setTooltip(Text.literal("左上角状态文本（扫描/预测数量与种子来源）"))
                .setSaveConsumer(v -> c.showHud = v)
                .build());
        general.addEntry(eb.startBooleanToggle(Text.literal("HUD 黑色背景"), c.hudBackground)
                .setDefaultValue(true)
                .setTooltip(Text.literal("关闭后左上角只显示文字，不画黑底"))
                .setSaveConsumer(v -> c.hudBackground = v)
                .build());
        general.addEntry(eb.startEnumSelector(Text.literal("HUD 预设位置"), HudPos.class, HudPos.of(c.hudPos))
                .setDefaultValue(HudPos.TOP_LEFT)
                .setTooltip(Text.literal("也可选「自由拖动」后在弹出的界面里拖到任意位置并自动吸附"))
                .setSaveConsumer(v -> c.hudPos = v.name())
                .build());
        general.addEntry(eb.startBooleanToggle(Text.literal("打开 HUD 自由拖动界面（保存时进入）"), false)
                .setTooltip(Text.literal("打开此开关并点击「保存」，会进入拖动界面：按住黑框拖到任意位置，靠近边缘或中线自动吸附"))
                .setSaveConsumer(v -> { if (v) openHudMove[0] = true; })
                .build());

        // ---- 范围 ----
        ConfigCategory ranges = builder.getOrCreateCategory(Text.literal("范围"));
        ranges.addEntry(eb.startIntSlider(Text.literal("扫描半径（区块）"), c.scanRadiusChunks, 1, 16)
                .setDefaultValue(4)
                .setTooltip(Text.literal("对已加载区块做真实扫描的范围"))
                .setSaveConsumer(v -> c.scanRadiusChunks = v)
                .build());
        ranges.addEntry(eb.startIntSlider(Text.literal("预测半径（区块）"), c.predictRadiusChunks, 1, 16)
                .setDefaultValue(6)
                .setTooltip(Text.literal("种子预测覆盖的范围（不影响已加载区块）"))
                .setSaveConsumer(v -> c.predictRadiusChunks = v)
                .build());
        ranges.addEntry(eb.startIntSlider(Text.literal("显示半径（区块）"), c.showRadiusChunks, 1, 16)
                .setDefaultValue(8)
                .setTooltip(Text.literal("画面上渲染矿框的范围"))
                .setSaveConsumer(v -> c.showRadiusChunks = v)
                .build());
        ranges.addEntry(eb.startEnumSelector(Text.literal("距离过滤范围形状"), RangeShape.class, RangeShape.of(c.rangeShape))
                .setDefaultValue(RangeShape.OFF)
                .setTooltip(Text.literal("OFF=按区块范围显示  SPHERE=以玩家为球心球形  CYLINDER=以玩家为轴心水平圆柱（竖井推荐）"))
                .setSaveConsumer(v -> c.rangeShape = v.name())
                .build());
        ranges.addEntry(eb.startIntSlider(Text.literal("球形/柱形半径（格）"), c.rangeRadiusBlocks, 4, 128)
                .setDefaultValue(32)
                .setTooltip(Text.literal("距离玩家的格数上限（上面选了球形或柱形时生效）"))
                .setSaveConsumer(v -> c.rangeRadiusBlocks = v)
                .build());
        ranges.addEntry(eb.startBooleanToggle(Text.literal("启用垂直范围限制"), c.verticalRangeEnabled)
                .setDefaultValue(false)
                .setSaveConsumer(v -> c.verticalRangeEnabled = v)
                .build());
        ranges.addEntry(eb.startIntSlider(Text.literal("最小 Y"), c.minY, -64, 319)
                .setDefaultValue(-64)
                .setSaveConsumer(v -> c.minY = v)
                .build());
        ranges.addEntry(eb.startIntSlider(Text.literal("最大 Y"), c.maxY, -63, 320)
                .setDefaultValue(320)
                .setSaveConsumer(v -> c.maxY = v)
                .build());

        // ---- 渲染 ----
        ConfigCategory render = builder.getOrCreateCategory(Text.literal("渲染"));
        render.addEntry(eb.startEnumSelector(Text.literal("样式"), Style.class, Style.of(c.outlineStyle))
                .setDefaultValue(Style.PER_BLOCK)
                .setTooltip(Text.literal("逐方块框线 / 矿簇描边（贴合矿簇阶梯外轮廓，P2 效果，推荐） / 矿簇外接框 / 点模式（矿簇中心画点）"))
                .setSaveConsumer(v -> c.outlineStyle = v.name())
                .build());
        render.addEntry(eb.startEnumSelector(Text.literal("边框 / 面渲染"), RenderMode.class, RenderMode.of(c.renderMode))
                .setDefaultValue(RenderMode.BORDER)
                .setTooltip(Text.literal("边框渲染：画线框\n面渲染：只画矿簇最外层的面（矿与矿之间的内面不画），提亮半透明"))
                .setSaveConsumer(v -> c.renderMode = v.name())
                .build());
        render.addEntry(eb.startBooleanToggle(Text.literal("点模式显示数量数字"), c.pointLabelEnabled)
                .setDefaultValue(true)
                .setTooltip(Text.literal("点模式下，在距离内的矿簇点上方显示数量（2D 文字，始终朝向屏幕）"))
                .setSaveConsumer(v -> c.pointLabelEnabled = v)
                .build());
        render.addEntry(eb.startIntSlider(Text.literal("数字显示距离（格）"), c.pointLabelDistance, 0, 64)
                .setDefaultValue(8)
                .setTooltip(Text.literal("默认 8 格 = 0.5 区块。小于此距离显示数量，远处只显示点"))
                .setSaveConsumer(v -> c.pointLabelDistance = v)
                .build());
        // 线宽用整数滑条 10..200 映射 0.01..0.20，拖动更顺滑
        render.addEntry(eb.startIntSlider(Text.literal("线框粗细"), Math.round(c.lineThickness * 1000f), 10, 200)
                .setDefaultValue(45)
                .setTextGetter(v -> Text.literal(String.format("%.3f 格", v / 1000f)))
                .setTooltip(Text.literal("描边四棱柱的粗细（拖动调整）"))
                .setSaveConsumer(v -> c.lineThickness = v / 1000f)
                .build());
        render.addEntry(eb.startFloatField(Text.literal("填充不透明度"), c.fillOpacity)
                .setDefaultValue(0.15f)
                .setMin(0f).setMax(1f)
                .setTooltip(Text.literal("0=不填充，1=不透明"))
                .setSaveConsumer(v -> c.fillOpacity = v)
                .build());

        // ---- 种子 ----
        ConfigCategory seed = builder.getOrCreateCategory(Text.literal("种子"));
        seed.addEntry(eb.startStrField(Text.literal("手动种子（多人用）"), c.manualSeed == null ? "" : c.manualSeed)
                .setDefaultValue("")
                .setErrorSupplier(s -> {
                    if (s == null || s.isEmpty()) return Optional.empty();
                    try {
                        Long.parseLong(s.trim());
                        return Optional.empty();
                    } catch (NumberFormatException e) {
                        return Optional.of(Text.literal("必须是整数（或留空=自动）"));
                    }
                })
                .setTooltip(Text.literal("单人模式自动获取；多人服务器在此填世界种子。/seed 显示。"))
                .setSaveConsumer(v -> c.manualSeed = v.trim())
                .build());
        seed.addEntry(eb.startBooleanToggle(Text.literal("自动捕获 /seed 结果填入种子"), c.autoCaptureSeed)
                .setDefaultValue(true)
                .setTooltip(Text.literal("你在聊天栏输入 /seed（或 /oox seedquery）后，自动读取服务器回复的世界种子填到上面"))
                .setSaveConsumer(v -> c.autoCaptureSeed = v)
                .build());
        seed.addEntry(eb.startBooleanToggle(Text.literal("按世界保存扫描数据"), c.persistWorldData)
                .setDefaultValue(true)
                .setTooltip(Text.literal("每个存档/服务器+维度分别保存扫描结果到 config/ore_outline_xray/worlds/，换世界不串数据"))
                .setSaveConsumer(v -> c.persistWorldData = v)
                .build());
        seed.addEntry(eb.startBooleanToggle(Text.literal("种子自检"), c.autoSeedSelfCheck)
                .setDefaultValue(true)
                .setTooltip(Text.literal("预测与实测对不上时自动停止预测（防错显示）"))
                .setSaveConsumer(v -> c.autoSeedSelfCheck = v)
                .build());

        // ---- 矿种 ----
        ConfigCategory ores = builder.getOrCreateCategory(Text.literal("矿种"));
        for (OreKind kind : OreKind.values()) {
            net.minecraft.text.MutableText label = Text.literal(kind.zhName)
                    .append(Text.literal("  ■").styled(st -> st.withColor(net.minecraft.text.TextColor.fromRgb(kind.rgb))))
                    .append(Text.literal("  " + kind.id).styled(st -> st.withColor(net.minecraft.text.TextColor.fromRgb(0x999999))));
            ores.addEntry(eb.startBooleanToggle(
                            label,
                            c.isOreEnabled(kind.id))
                    .setDefaultValue(kind.defaultEnabled)
                    .setSaveConsumer(v -> c.setOreEnabled(kind.id, v))
                    .build());
        }

        return builder.build();
    }

    /** 与配置字符串对应的模式枚举（仅用于 UI 下拉）。 */
    public enum Mode {
        SCAN, SEED, HYBRID;

        static Mode of(String s) {
            try {
                return Mode.valueOf(s);
            } catch (Exception e) {
                return HYBRID;
            }
        }

        @Override
        public String toString() {
            return switch (this) {
                case SCAN -> "扫描（SCAN）";
                case SEED -> "种子预测（SEED）";
                case HYBRID -> "混合（HYBRID）";
            };
        }
    }

    public enum HudPos {
        TOP_LEFT, BOTTOM_LEFT, TOP_RIGHT, BOTTOM_RIGHT, CENTER, CUSTOM;

        static HudPos of(String s) {
            if (s == null) return TOP_LEFT;
            try { return HudPos.valueOf(s); } catch (Exception e) { return TOP_LEFT; }
        }

        @Override
        public String toString() {
            return switch (this) {
                case TOP_LEFT -> "左上角";
                case BOTTOM_LEFT -> "左下角";
                case TOP_RIGHT -> "右上角";
                case BOTTOM_RIGHT -> "右下角";
                case CENTER -> "屏幕居中";
                case CUSTOM -> "自由位置（自定义坐标）";
            };
        }
    }

    public enum RangeShape {
        OFF, SPHERE, CYLINDER;

        static RangeShape of(String s) {
            if (s == null) return OFF;
            try { return RangeShape.valueOf(s); } catch (Exception e) { return OFF; }
        }

        @Override
        public String toString() {
            return switch (this) {
                case OFF -> "关闭（按区块范围）";
                case SPHERE -> "球形（按到玩家直线距离）";
                case CYLINDER -> "柱形（水平半径，忽略高度差）";
            };
        }
    }

    public enum RenderMode {
        BORDER, FACE;

        static RenderMode of(String s) {
            try { return RenderMode.valueOf(s); } catch (Exception e) { return BORDER; }
        }

        @Override
        public String toString() {
            return switch (this) {
                case BORDER -> "边框渲染";
                case FACE -> "面渲染（矿簇外露面）";
            };
        }
    }

    public enum Style {
        PER_BLOCK, CLUSTER, VEIN_BOX, POINT;

        static Style of(String s) {
            if ("CHUNK_OUTLINE".equals(s)) return CLUSTER;
            try {
                return Style.valueOf(s);
            } catch (Exception e) {
                return PER_BLOCK;
            }
        }

        @Override
        public String toString() {
            return switch (this) {
                case PER_BLOCK -> "逐方块框线";
                case CLUSTER -> "矿簇描边（贴合外形，P2）";
                case VEIN_BOX -> "矿簇外接框（长方体）";
                case POINT -> "点模式（矿簇中心点）";
            };
        }
    }
}
