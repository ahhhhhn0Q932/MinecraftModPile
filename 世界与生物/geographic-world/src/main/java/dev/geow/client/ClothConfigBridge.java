package dev.geow.client;

import dev.geow.GeoConfig;
import me.shedaniel.clothconfig2.api.ConfigBuilder;
import me.shedaniel.clothconfig2.api.ConfigCategory;
import me.shedaniel.clothconfig2.api.ConfigEntryBuilder;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;

/** Cloth Config 界面桥接：仅在 cloth-config 已安装时由入口反射调用。 */
public final class ClothConfigBridge {
    private ClothConfigBridge() {}

    public static Screen create(Screen parent) {
        GeoConfig cfg = GeoConfig.get();
        ConfigBuilder b = ConfigBuilder.create().setParentScreen(parent).setTitle(Text.literal("Geographic World 设置"));
        ConfigCategory general = b.getOrCreateCategory(Text.literal("常规"));
        ConfigEntryBuilder eb = b.entryBuilder();

        boolean[] oreGeo = {cfg.oreGeoEnabled};
        boolean[] physWind = {cfg.physicalWindEnabled};
        boolean[] hudBg = {cfg.hudOpaqueBackground};
        boolean[] anim = {cfg.uiAnimationsEnabled};
        boolean[] defGeo = {cfg.defaultToGeoWorldPreset};
        boolean[] autoAvoid = {cfg.hudAutoAvoid};
        boolean[] dbg = {cfg.hudDebugMode};
        boolean[] gw = {cfg.geoWeatherEnabled};
        boolean[] fs = {cfg.foliageSeasonColorsEnabled};
        Integer[] hudPos = {cfg.hudPresetPos};

        general.addEntry(eb.startIntSlider(Text.literal("世界高度上限档位（448/512/576/640）"), cfg.worldHeightTop, 448, 640)
                .setDefaultValue(576).setSaveConsumer(v -> cfg.worldHeightTop = (v <= 464 ? 448 : v <= 544 ? 512 : v <= 608 ? 576 : 640)).build());
        general.addEntry(eb.startBooleanToggle(Text.literal("物理风场（地转偏向力+地形绕流；关闭用经验风带）"), physWind[0])
                .setDefaultValue(true).setSaveConsumer(v -> physWind[0] = v).build());
        general.addEntry(eb.startBooleanToggle(Text.literal("矿物地理富集（Step 3 生效）"), oreGeo[0])
                .setDefaultValue(false).setSaveConsumer(v -> oreGeo[0] = v).build());
        general.addEntry(eb.startEnumSelector(Text.literal("纬度 HUD 预设位置（仅 5 个预设，不拖动）"), HudPosOption.class, HudPosOption.values()[cfg.hudPresetPos])
                .setSaveConsumer(v -> hudPos[0] = v.ordinal()).build());
        general.addEntry(eb.startBooleanToggle(Text.literal("创建新世界默认选中「更地理的世界」预设"), defGeo[0])
                .setDefaultValue(true).setSaveConsumer(v -> defGeo[0] = v).build());
        general.addEntry(eb.startBooleanToggle(Text.literal("界面动画（入场滑入与按钮点击反馈）"), anim[0])
                .setDefaultValue(true).setSaveConsumer(v -> anim[0] = v).build());
        general.addEntry(eb.startBooleanToggle(Text.literal("树叶季节染色（春秋嫩绿/秋金黄/冬灰褐）"), fs[0])
                .setDefaultValue(true).setSaveConsumer(v -> fs[0] = v).build());
        general.addEntry(eb.startBooleanToggle(Text.literal("地理化降水频率（按纬度/气候带/季节控制雨雪）"), gw[0])
                .setDefaultValue(true).setSaveConsumer(v -> gw[0] = v).build());
        general.addEntry(eb.startBooleanToggle(Text.literal("HUD 调试模式（显示气候/板块/昼长等诊断）"), dbg[0])
                .setDefaultValue(false).setSaveConsumer(v -> dbg[0] = v).build());
        general.addEntry(eb.startBooleanToggle(Text.literal("HUD 自动避让（冲突时自动下移，避开小地图/矿石透视）"), autoAvoid[0])
                .setDefaultValue(true).setSaveConsumer(v -> autoAvoid[0] = v).build());
        general.addEntry(eb.startBooleanToggle(Text.literal("HUD 实色不透明背景"), hudBg[0])
                .setDefaultValue(true).setSaveConsumer(v -> hudBg[0] = v).build());

        b.setSavingRunnable(() -> {
            cfg.oreGeoEnabled = oreGeo[0];
            cfg.physicalWindEnabled = physWind[0];
            cfg.hudOpaqueBackground = hudBg[0];
            cfg.uiAnimationsEnabled = anim[0];
            cfg.defaultToGeoWorldPreset = defGeo[0];
            cfg.hudAutoAvoid = autoAvoid[0];
            cfg.hudDebugMode = dbg[0];
            cfg.geoWeatherEnabled = gw[0];
            cfg.foliageSeasonColorsEnabled = fs[0];
            cfg.hudPresetPos = hudPos[0];
            cfg.save();
        });
        return b.build();
    }

    public enum HudPosOption {
        左上, 左下, 右上, 右下, 顶部居中
    }
}
