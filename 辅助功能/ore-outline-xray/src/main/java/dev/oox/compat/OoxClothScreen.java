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
        ConfigBuilder builder = ConfigBuilder.create()
                .setParentScreen(parent)
                .setTitle(Text.literal("矿石透视设置"))
                .setSavingRunnable(() -> {
                    c.save();
                    OreOutlineXray.onConfigChanged();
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
                .setTooltip(Text.literal("逐方块框线 / 矿簇描边（只画外轮廓，类发光） / 矿簇外接框"))
                .setSaveConsumer(v -> c.outlineStyle = v.name())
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
        seed.addEntry(eb.startBooleanToggle(Text.literal("种子自检"), c.autoSeedSelfCheck)
                .setDefaultValue(true)
                .setTooltip(Text.literal("预测与实测对不上时自动停止预测（防错显示）"))
                .setSaveConsumer(v -> c.autoSeedSelfCheck = v)
                .build());

        // ---- 矿种 ----
        ConfigCategory ores = builder.getOrCreateCategory(Text.literal("矿种"));
        for (OreKind kind : OreKind.values()) {
            ores.addEntry(eb.startBooleanToggle(
                            Text.literal(kind.zhName + " (" + kind.id + ")"),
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

    public enum Style {
        PER_BLOCK, CLUSTER, VEIN_BOX;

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
                case PER_BLOCK -> "逐方块框线（最密集）";
                case CLUSTER -> "矿簇描边（只画外轮廓）";
                case VEIN_BOX -> "矿簇外接框（最省）";
            };
        }
    }
}
