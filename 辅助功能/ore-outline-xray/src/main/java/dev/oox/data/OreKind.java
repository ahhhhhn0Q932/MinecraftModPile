package dev.oox.data;

import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Map;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;

/**
 * 内置矿种表：方块 -> 矿种，含颜色与默认名称。
 * 配色风格参考高对比纯色调：煤近黑、钻石亮青、残骸深棕、粗铜块归粗铜独立项等。
 */
public enum OreKind {
    DIAMOND("diamond", "钻石", 0x4DFFEE, true,
            Blocks.DIAMOND_ORE, Blocks.DEEPSLATE_DIAMOND_ORE),
    ANCIENT_DEBRIS("ancient_debris", "远古残骸", 0x7A3E14, true,
            Blocks.ANCIENT_DEBRIS),
    EMERALD("emerald", "绿宝石", 0x2EE65B, true,
            Blocks.EMERALD_ORE, Blocks.DEEPSLATE_EMERALD_ORE),
    GOLD("gold", "金", 0xFFD232, true,
            Blocks.GOLD_ORE, Blocks.DEEPSLATE_GOLD_ORE),
    NETHER_GOLD("nether_gold", "下界金矿", 0xFFD232, true,
            Blocks.NETHER_GOLD_ORE),
    RAW_GOLD("raw_gold", "粗金块", 0xFFD232, false,
            Blocks.RAW_GOLD_BLOCK),
    IRON("iron", "铁", 0xF0C8A5, true,
            Blocks.IRON_ORE, Blocks.DEEPSLATE_IRON_ORE),
    REDSTONE("redstone", "红石", 0xFF3838, true,
            Blocks.REDSTONE_ORE, Blocks.DEEPSLATE_REDSTONE_ORE),
    LAPIS("lapis", "青金石", 0x356BFF, true,
            Blocks.LAPIS_ORE, Blocks.DEEPSLATE_LAPIS_ORE),
    COPPER("copper", "铜", 0xD97B35, false,
            Blocks.COPPER_ORE, Blocks.DEEPSLATE_COPPER_ORE),
    RAW_COPPER("raw_copper", "粗铜块", 0xD97B35, false,
            Blocks.RAW_COPPER_BLOCK),
    COAL("coal", "煤", 0x1C1C1C, false,
            Blocks.COAL_ORE, Blocks.DEEPSLATE_COAL_ORE),
    QUARTZ("quartz", "下界石英", 0xF5F0E1, true,
            Blocks.NETHER_QUARTZ_ORE);

    public final String id;
    public final String zhName;
    public final int rgb;
    public final boolean defaultEnabled;
    public final Block[] blocks;

    OreKind(String id, String zhName, int rgb, boolean defaultEnabled, Block... blocks) {
        this.id = id;
        this.zhName = zhName;
        this.rgb = rgb;
        this.defaultEnabled = defaultEnabled;
        this.blocks = blocks;
    }

    private static final Map<Block, OreKind> LOOKUP = new IdentityHashMap<>();

    static {
        for (OreKind k : values()) {
            for (Block b : k.blocks) LOOKUP.put(b, k);
        }
    }

    /** O(1) 按 Block 对象查找矿种；非矿返回 null。 */
    public static OreKind of(Block block) {
        return LOOKUP.get(block);
    }

    public static OreKind fromId(String id) {
        if (id == null) return null;
        String s = id.toLowerCase(Locale.ROOT);
        for (OreKind k : values()) if (k.id.equals(s)) return k;
        return null;
    }

    public static boolean[] enabledArray(java.util.function.Predicate<OreKind> test) {
        boolean[] arr = new boolean[values().length];
        for (OreKind k : values()) arr[k.ordinal()] = test.test(k);
        return arr;
    }
}
