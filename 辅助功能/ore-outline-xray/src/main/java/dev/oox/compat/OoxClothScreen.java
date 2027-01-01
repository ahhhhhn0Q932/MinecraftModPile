package dev.oox.compat;

import dev.oox.OreOutlineXray;
import dev.oox.config.OoxConfig;
import dev.oox.data.OreKind;
import java.util.Optional;
import me.shedaniel.clothconfig2.api.ConfigBuilder;
import me.shedaniel.clothconfig2.api.ConfigCategory;
import me.shedaniel.clothconfig2.api.ConfigEntryBuilder;
import me.shedaniel.clothconfig2.impl.builders.SubCategoryBuilder;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;

/**
 * 基于 Cloth Config 的可视化设置界面（分层次折叠子分类，方便查找）。
 * 所有修改点击「保存」后写回配置文件并立即生效。
 */
public final class OoxClothScreen {

    private OoxClothScreen() {}

    public static Screen build(Screen parent) {
        final boolean[] openHudMove = {false};
        OoxConfig c = OreOutlineXray.config();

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

        // ==================== 1. 常规 ====================
        ConfigCategory general = builder.getOrCreateCategory(Text.literal("① 常规"));

        SubCategoryBuilder basic = sub(eb, "基本开关", "V 键开关、搜索模式与主开关");
        basic.add(eb.startBooleanToggle(Text.literal("开启透视"), c.enabled)
                .setDefaultValue(false)
                .setSaveConsumer(v -> c.enabled = v).build());
        basic.add(eb.startEnumSelector(Text.literal("搜索模式"), Mode.class, Mode.of(c.mode))
                .setDefaultValue(Mode.HYBRID)
                .setTooltip(Text.literal("扫描=只扫已加载区块；种子预测=推算未加载区域；混合=两者结合"))
                .setSaveConsumer(v -> c.mode = v.name()).build());
        general.addEntry(basic.build());

        SubCategoryBuilder hud = sub(eb, "HUD 状态栏设置", "开关、背景、预设位置与自由拖动");
        hud.add(eb.startBooleanToggle(Text.literal("显示 HUD"), c.showHud)
                .setDefaultValue(true)
                .setSaveConsumer(v -> c.showHud = v).build());
        hud.add(eb.startBooleanToggle(Text.literal("HUD 黑色背景"), c.hudBackground)
                .setDefaultValue(true)
                .setSaveConsumer(v -> c.hudBackground = v).build());
        hud.add(eb.startEnumSelector(Text.literal("HUD 预设位置"), HudPos.class, HudPos.of(c.hudPos))
                .setDefaultValue(HudPos.TOP_LEFT)
                .setSaveConsumer(v -> c.hudPos = v.name()).build());
        hud.add(eb.startBooleanToggle(Text.literal("打开自由拖动界面（保存后进入）"), false)
                .setTooltip(Text.literal("开启此开关并点击保存，进入拖动界面拖到任意位置（靠近边缘自动吸附）。也可直接输入 /oox hudmove"))
                .setSaveConsumer(v -> { if (v) openHudMove[0] = true; }).build());
        general.addEntry(hud.build());

        // ==================== 2. 外观与渲染 ====================
        ConfigCategory renderCat = builder.getOrCreateCategory(Text.literal("② 外观与渲染"));

        SubCategoryBuilder styleSub = sub(eb, "渲染样式（模式）", "切换矿点的显示方式与颜色亮度");
        styleSub.add(eb.startEnumSelector(Text.literal("样式"), Style.class, Style.of(c.outlineStyle))
                .setDefaultValue(Style.CLUSTER)
                .setTooltip(Text.literal("矿簇描边=贴合外轮廓；逐方块=每格框；外接框=长方体框；点模式=画圆点"))
                .setSaveConsumer(v -> c.outlineStyle = v.name()).build());
        styleSub.add(eb.startEnumSelector(Text.literal("边框 / 面渲染"), RenderMode.class, RenderMode.of(c.renderMode))
                .setDefaultValue(RenderMode.BORDER)
                .setTooltip(Text.literal("边框=画线框；面渲染=只画矿簇最外层的半透明大面（两者严格独立）"))
                .setSaveConsumer(v -> c.renderMode = v.name()).build());
        styleSub.add(eb.startIntSlider(Text.literal("颜色亮度"), Math.round(c.colorBrightness * 100f), 15, 100)
                .setDefaultValue(75)
                .setTextGetter(v -> Text.literal(v + "%"))
                .setTooltip(Text.literal("调节所有描边、面与圆点的亮度，避免颜色太亮刺眼（默认 75%，越低越暗）"))
                .setSaveConsumer(v -> c.colorBrightness = v / 100f).build());
        renderCat.addEntry(styleSub.build());

        SubCategoryBuilder borderSub = sub(eb, "线框参数（边框模式）", "线框粗细与填充");
        borderSub.add(eb.startIntSlider(Text.literal("线框粗细"), Math.round(c.lineThickness * 1000f), 10, 200)
                .setDefaultValue(35)
                .setTextGetter(v -> Text.literal(String.format("%.3f 格", v / 1000f)))
                .setSaveConsumer(v -> c.lineThickness = v / 1000f).build());
        borderSub.add(eb.startFloatField(Text.literal("填充不透明度"), c.fillOpacity)
                .setDefaultValue(0.15f).setMin(0f).setMax(1f)
                .setTooltip(Text.literal("边框模式不画填充，此值仅用于面渲染的最低亮度参考"))
                .setSaveConsumer(v -> c.fillOpacity = v).build());
        renderCat.addEntry(borderSub.build());

        SubCategoryBuilder pointSub = sub(eb, "点模式专属设置", "数字显示、准心瞄准、点的大小");
        pointSub.add(eb.startBooleanToggle(Text.literal("显示数字（按距离）"), c.pointLabelEnabled)
                .setDefaultValue(true)
                .setTooltip(Text.literal("开启后，在设定距离内的矿簇圆点上方显示矿石数量"))
                .setSaveConsumer(v -> c.pointLabelEnabled = v).build());
        pointSub.add(eb.startIntSlider(Text.literal("数字显示距离（格）"), c.pointLabelDistance, 1, 96)
                .setDefaultValue(8)
                .setTooltip(Text.literal("默认 8 格 = 0.5 区块。只在该距离内显示普通数字"))
                .setSaveConsumer(v -> c.pointLabelDistance = v).build());
        pointSub.add(eb.startBooleanToggle(Text.literal("准心指向时显示数字"), c.pointLabelTargetEnabled)
                .setDefaultValue(true)
                .setTooltip(Text.literal("即使超出上面的距离，只要准心对准某个圆点，也会以金框标签显示它的数量"))
                .setSaveConsumer(v -> c.pointLabelTargetEnabled = v).build());
        pointSub.add(eb.startIntSlider(Text.literal("准心判定范围（像素）"), c.pointTargetTolerancePx, 4, 60)
                .setDefaultValue(20)
                .setTooltip(Text.literal("准心离圆点多近算「对准」；只显示最近的一个点"))
                .setSaveConsumer(v -> c.pointTargetTolerancePx = v).build());
        pointSub.add(eb.startIntSlider(Text.literal("准心显示最大距离（格）"), c.pointTargetMaxDistance, 4, 128)
                .setDefaultValue(30)
                .setTooltip(Text.literal("超过这个距离的矿点，准心指着也不显示数字（默认 30 格）"))
                .setSaveConsumer(v -> c.pointTargetMaxDistance = v).build());
        renderCat.addEntry(pointSub.build());

        // ==================== 3. 透视范围 ====================
        ConfigCategory ranges = builder.getOrCreateCategory(Text.literal("③ 透视范围"));

        SubCategoryBuilder chunkSub = sub(eb, "区块显示半径", "扫描、预测与绘制的区块范围");
        chunkSub.add(eb.startIntSlider(Text.literal("扫描半径（区块）"), c.scanRadiusChunks, 1, 16)
                .setDefaultValue(4).setSaveConsumer(v -> c.scanRadiusChunks = v).build());
        chunkSub.add(eb.startIntSlider(Text.literal("预测半径（区块）"), c.predictRadiusChunks, 1, 16)
                .setDefaultValue(6).setSaveConsumer(v -> c.predictRadiusChunks = v).build());
        chunkSub.add(eb.startIntSlider(Text.literal("显示半径（区块）"), c.showRadiusChunks, 1, 16)
                .setDefaultValue(8).setSaveConsumer(v -> c.showRadiusChunks = v).build());
        ranges.addEntry(chunkSub.build());

        SubCategoryBuilder shapeSub = sub(eb, "距离过滤形状（球形/柱形）", "按与玩家的实际距离筛选矿石");
        shapeSub.add(eb.startEnumSelector(Text.literal("距离过滤范围形状"), RangeShape.class, RangeShape.of(c.rangeShape))
                .setDefaultValue(RangeShape.OFF)
                .setTooltip(Text.literal("球形=三维距离不超过半径；柱形=水平距离不超过半径、不限高度"))
                .setSaveConsumer(v -> c.rangeShape = v.name()).build());
        shapeSub.add(eb.startIntSlider(Text.literal("球形/柱形半径（格）"), c.rangeRadiusBlocks, 4, 128)
                .setDefaultValue(32).setSaveConsumer(v -> c.rangeRadiusBlocks = v).build());
        ranges.addEntry(shapeSub.build());

        SubCategoryBuilder ySub = sub(eb, "垂直高度限制", "限制只在某个 Y 区间透视");
        ySub.add(eb.startBooleanToggle(Text.literal("启用垂直范围限制"), c.verticalRangeEnabled)
                .setDefaultValue(false).setSaveConsumer(v -> c.verticalRangeEnabled = v).build());
        ySub.add(eb.startIntSlider(Text.literal("最小 Y"), c.minY, -64, 319)
                .setDefaultValue(-64).setSaveConsumer(v -> c.minY = v).build());
        ySub.add(eb.startIntSlider(Text.literal("最大 Y"), c.maxY, -63, 320)
                .setDefaultValue(320).setSaveConsumer(v -> c.maxY = v).build());
        ranges.addEntry(ySub.build());

        // ==================== 4. 种子与世界数据 ====================
        ConfigCategory seed = builder.getOrCreateCategory(Text.literal("④ 种子与世界数据"));

        SubCategoryBuilder seedSub = sub(eb, "世界种子设置", "自动捕获 /seed 或手动输入种子");
        seedSub.add(eb.startStrField(Text.literal("手动种子（多人用）"), c.manualSeed == null ? "" : c.manualSeed)
                .setDefaultValue("")
                .setErrorSupplier(s -> {
                    if (s == null || s.isEmpty()) return Optional.empty();
                    try { Long.parseLong(s.trim()); return Optional.empty(); }
                    catch (NumberFormatException e) { return Optional.of(Text.literal("必须是整数（或留空=自动）")); }
                })
                .setSaveConsumer(v -> c.manualSeed = v.trim()).build());
        seedSub.add(eb.startBooleanToggle(Text.literal("自动捕获 /seed 结果填入"), c.autoCaptureSeed)
                .setDefaultValue(true)
                .setTooltip(Text.literal("你在聊天栏输入 /seed 后自动读取回复的数字填入上方"))
                .setSaveConsumer(v -> c.autoCaptureSeed = v).build());
        seedSub.add(eb.startBooleanToggle(Text.literal("种子自检"), c.autoSeedSelfCheck)
                .setDefaultValue(true)
                .setSaveConsumer(v -> c.autoSeedSelfCheck = v).build());
        seed.addEntry(seedSub.build());

        SubCategoryBuilder storeSub = sub(eb, "按世界保存扫描数据", "不同世界分别缓存互不干扰");
        storeSub.add(eb.startBooleanToggle(Text.literal("按世界隔离并保存"), c.persistWorldData)
                .setDefaultValue(true)
                .setTooltip(Text.literal("数据保存在 config/ore_outline_xray/worlds/ 目录下，输入 /oox clearworld 可清除当前世界缓存"))
                .setSaveConsumer(v -> c.persistWorldData = v).build());
        seed.addEntry(storeSub.build());

        // ==================== 5. 矿种开关 ====================
        ConfigCategory ores = builder.getOrCreateCategory(Text.literal("⑤ 矿种开关（带色标）"));
        for (OreKind kind : OreKind.values()) {
            net.minecraft.text.MutableText label = Text.literal(kind.zhName)
                    .append(Text.literal("  ■").styled(st -> st.withColor(net.minecraft.text.TextColor.fromRgb(kind.rgb))))
                    .append(Text.literal("  " + kind.id).styled(st -> st.withColor(net.minecraft.text.TextColor.fromRgb(0x999999))));
            ores.addEntry(eb.startBooleanToggle(label, c.isOreEnabled(kind.id))
                    .setDefaultValue(kind.defaultEnabled)
                    .setSaveConsumer(v -> c.setOreEnabled(kind.id, v)).build());
        }

        // ==================== 6. 快捷键（组合键，不占用原版单键） ====================
        ConfigCategory keysCat = builder.getOrCreateCategory(Text.literal("⑥ 快捷键（支持 Alt/Ctrl/Shift 组合）"));
        keysCat.addEntry(eb.startTextDescription(Text.literal(
                "组合快捷键不占用原版单键位，不会与别的 Mod 抢键。下方可自由修改修饰键与按键；选「无（单键触发）」即恢复纯单键（如 V）。")).build());
        addComboEntries(keysCat, eb, "开关透视", dev.oox.keybind.OoxKeybinds.toggleCombo);
        addComboEntries(keysCat, eb, "轮换渲染样式", dev.oox.keybind.OoxKeybinds.renderCombo);
        addComboEntries(keysCat, eb, "轮换搜索模式", dev.oox.keybind.OoxKeybinds.searchCombo);
        addComboEntries(keysCat, eb, "切换边框/面", dev.oox.keybind.OoxKeybinds.borderFaceCombo);

        return builder.build();
    }

    private static void addComboEntries(ConfigCategory cat, ConfigEntryBuilder eb, String label,
                                        dev.oox.keybind.OoxKeybinds.Combo combo) {
        cat.addEntry(eb.startEnumSelector(Text.literal(label + " - 修饰键"), ModChoice.class, ModChoice.ofMask(combo.modifierMask))
                .setDefaultValue(ModChoice.ofMask(combo.modifierMask))
                .setSaveConsumer(v -> { combo.modifierMask = v.mask; dev.oox.keybind.OoxKeybinds.save(); }).build());
        cat.addEntry(eb.startEnumSelector(Text.literal(label + " - 按键"), KeyChoice.class, KeyChoice.ofCode(combo.keyCode))
                .setDefaultValue(KeyChoice.ofCode(combo.keyCode))
                .setSaveConsumer(v -> { combo.keyCode = v.code; dev.oox.keybind.OoxKeybinds.save(); }).build());
    }

    public enum ModChoice {
        NONE(0, "无（单键触发）"),
        ALT(1, "Alt"),
        CTRL(2, "Ctrl"),
        SHIFT(4, "Shift"),
        ALT_SHIFT(5, "Alt + Shift"),
        CTRL_ALT(3, "Ctrl + Alt"),
        ALT_CTRL_SHIFT(7, "Alt + Ctrl + Shift");

        final int mask;
        ModChoice(int mask, String label) { this.mask = mask; this.label = label; }
        private final String label;
        static ModChoice ofMask(int m) {
            for (ModChoice c : values()) if (c.mask == m) return c;
            return ALT;
        }
        @Override public String toString() { return label; }
    }

    public enum KeyChoice {
        KEY_V(org.lwjgl.glfw.GLFW.GLFW_KEY_V),
        KEY_R(org.lwjgl.glfw.GLFW.GLFW_KEY_R),
        KEY_G(org.lwjgl.glfw.GLFW.GLFW_KEY_G),
        KEY_B(org.lwjgl.glfw.GLFW.GLFW_KEY_B),
        KEY_C(org.lwjgl.glfw.GLFW.GLFW_KEY_C),
        KEY_X(org.lwjgl.glfw.GLFW.GLFW_KEY_X),
        KEY_Z(org.lwjgl.glfw.GLFW.GLFW_KEY_Z),
        KEY_N(org.lwjgl.glfw.GLFW.GLFW_KEY_N),
        KEY_K(org.lwjgl.glfw.GLFW.GLFW_KEY_K),
        KEY_J(org.lwjgl.glfw.GLFW.GLFW_KEY_J),
        KEY_U(org.lwjgl.glfw.GLFW.GLFW_KEY_U),
        KEY_H(org.lwjgl.glfw.GLFW.GLFW_KEY_H),
        KEY_Y(org.lwjgl.glfw.GLFW.GLFW_KEY_Y),
        KEY_T(org.lwjgl.glfw.GLFW.GLFW_KEY_T),
        KEY_O(org.lwjgl.glfw.GLFW.GLFW_KEY_O),
        KEY_P(org.lwjgl.glfw.GLFW.GLFW_KEY_P),
        KEY_I(org.lwjgl.glfw.GLFW.GLFW_KEY_I),
        KEY_F(org.lwjgl.glfw.GLFW.GLFW_KEY_F),
        KEY_M(org.lwjgl.glfw.GLFW.GLFW_KEY_M),
        KEY_1(org.lwjgl.glfw.GLFW.GLFW_KEY_1),
        KEY_2(org.lwjgl.glfw.GLFW.GLFW_KEY_2),
        KEY_3(org.lwjgl.glfw.GLFW.GLFW_KEY_3),
        KEY_4(org.lwjgl.glfw.GLFW.GLFW_KEY_4),
        KEY_5(org.lwjgl.glfw.GLFW.GLFW_KEY_5),
        KEY_6(org.lwjgl.glfw.GLFW.GLFW_KEY_6),
        KEY_F6(org.lwjgl.glfw.GLFW.GLFW_KEY_F6),
        KEY_F7(org.lwjgl.glfw.GLFW.GLFW_KEY_F7),
        KEY_F8(org.lwjgl.glfw.GLFW.GLFW_KEY_F8),
        KEY_F9(org.lwjgl.glfw.GLFW.GLFW_KEY_F9),
        SPACE(org.lwjgl.glfw.GLFW.GLFW_KEY_SPACE),
        DISABLED(-1);

        final int code;
        KeyChoice(int code) { this.code = code; }
        static KeyChoice ofCode(int c) {
            for (KeyChoice k : values()) if (k.code == c) return k;
            return DISABLED;
        }
        @Override public String toString() {
            if (this == DISABLED) return "未绑定（禁用）";
            if (this == SPACE) return "空格";
            return name().substring(4);
        }
    }

    private static SubCategoryBuilder sub(ConfigEntryBuilder eb, String title, String tip) {
        SubCategoryBuilder b = eb.startSubCategory(Text.literal(title));
        b.setExpanded(false);
        b.setTooltip(Text.literal(tip));
        return b;
    }

    public enum Mode {
        SCAN, SEED, HYBRID;

        static Mode of(String s) {
            try { return Mode.valueOf(s); } catch (Exception e) { return HYBRID; }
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
                case CUSTOM -> "自由位置（拖动后）";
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
                case SPHERE -> "球形（直线距离）";
                case CYLINDER -> "柱形（水平半径，不限高度）";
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
            try { return Style.valueOf(s); } catch (Exception e) { return CLUSTER; }
        }

        @Override
        public String toString() {
            return switch (this) {
                case PER_BLOCK -> "逐方块框线";
                case CLUSTER -> "矿簇描边（贴合外形）";
                case VEIN_BOX -> "矿簇外接框（长方体）";
                case POINT -> "点模式（圆点 + 数量）";
            };
        }
    }
}
