package dev.oox.seed;

import dev.oox.data.OreKind;
import dev.oox.mixin.CountPlacementModifierAccessor;
import dev.oox.mixin.HeightRangePlacementModifierAccessor;
import dev.oox.mixin.RarityFilterPlacementModifierAccessor;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.util.math.random.Random;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.gen.HeightContext;
import net.minecraft.world.gen.chunk.ChunkGenerator;
import net.minecraft.world.gen.feature.ConfiguredFeature;
import net.minecraft.world.gen.feature.OreFeatureConfig;
import net.minecraft.world.gen.feature.PlacedFeature;
import net.minecraft.world.gen.feature.ScatteredOreFeature;
import net.minecraft.world.gen.heightprovider.HeightProvider;
import net.minecraft.world.gen.placementmodifier.BiomePlacementModifier;
import net.minecraft.world.gen.placementmodifier.CountPlacementModifier;
import net.minecraft.world.gen.placementmodifier.HeightRangePlacementModifier;
import net.minecraft.world.gen.placementmodifier.PlacementModifier;
import net.minecraft.world.gen.placementmodifier.RarityFilterPlacementModifier;
import net.minecraft.world.gen.placementmodifier.SquarePlacementModifier;

/**
 * 复刻原版矿石类 PlacedFeature 的放置修饰器链（1.20.1 原版矿石仅用到这五种）：
 * count / rarity_filter / in_square / height_range / biome。
 *
 * 关键语义：原版使用惰性 Stream.flatMap，每个位置在流过后续修饰器后立即进入
 * ConfiguredFeature.generate 消耗随机数，然后再取下一个位置。因此这里用递归回调
 * 逐个产出位置并立刻交给消费者，保证 RNG 消耗顺序与顺序一致。
 */
public final class PlacedFeatureSimulator {

    private PlacedFeatureSimulator() {}

    public static OreKind oreKindOf(PlacedFeature feature) {
        ConfiguredFeature<?, ?> cf = feature.feature().value();
        if (!(cf.config() instanceof OreFeatureConfig cfg)) return null;
        for (OreFeatureConfig.Target t : cfg.targets) {
            OreKind k = OreKind.of(t.state.getBlock());
            if (k != null) return k;
        }
        return null;
    }

    public static OreFeatureConfig oreConfigOf(PlacedFeature feature) {
        ConfiguredFeature<?, ?> cf = feature.feature().value();
        if (cf.config() instanceof OreFeatureConfig cfg) return cfg;
        return null;
    }

    public static boolean isScattered(PlacedFeature feature) {
        return feature.feature().value().feature() instanceof ScatteredOreFeature;
    }

    /** 判断是否只用到本模拟器支持的原版矿石修饰器组合。 */
    public static boolean usesOnlySupportedModifiers(PlacedFeature feature) {
        for (PlacementModifier mod : feature.placementModifiers()) {
            if (!(mod instanceof CountPlacementModifier
                    || mod instanceof RarityFilterPlacementModifier
                    || mod instanceof SquarePlacementModifier
                    || mod instanceof HeightRangePlacementModifier
                    || mod instanceof BiomePlacementModifier)) {
                return false;
            }
        }
        return true;
    }

    /**
     * 惰性遍历修饰器链并逐个产出位置。
     * 与 PlacedFeature.generate 的 Stream.flatMap + forEach 行为一致。
     */
    public static void forEachPosition(SeedGeneratorContext gctx, ChunkGenerator generator,
                                       PlacedFeature feature, Random random,
                                       int originX, int originY, int originZ,
                                       Consumer<int[]> consumer) {
        HeightContext heightContext = new HeightContext(generator, gctx.heightLimit());
        walk(feature, feature.placementModifiers(), 0, new int[]{originX, originY, originZ},
                gctx, generator, random, heightContext, consumer);
    }

    private static void walk(PlacedFeature feature, List<PlacementModifier> mods, int idx, int[] pos,
                             SeedGeneratorContext gctx, ChunkGenerator generator, Random random,
                             HeightContext heightContext, Consumer<int[]> consumer) {
        if (idx >= mods.size()) {
            consumer.accept(pos);
            return;
        }
        PlacementModifier mod = mods.get(idx);
        if (mod instanceof CountPlacementModifier count) {
            int n = ((CountPlacementModifierAccessor) (Object) count).oox$count().get(random);
            for (int i = 0; i < n; i++) {
                walk(feature, mods, idx + 1, pos, gctx, generator, random, heightContext, consumer);
            }
        } else if (mod instanceof RarityFilterPlacementModifier rarity) {
            int chance = ((RarityFilterPlacementModifierAccessor) (Object) rarity).oox$chance();
            if (random.nextFloat() < 1.0f / (float) chance) {
                walk(feature, mods, idx + 1, pos, gctx, generator, random, heightContext, consumer);
            }
        } else if (mod instanceof SquarePlacementModifier) {
            int x = pos[0] + random.nextInt(16);
            int z = pos[2] + random.nextInt(16);
            walk(feature, mods, idx + 1, new int[]{x, pos[1], z}, gctx, generator, random, heightContext, consumer);
        } else if (mod instanceof HeightRangePlacementModifier hr) {
            HeightProvider provider = ((HeightRangePlacementModifierAccessor) (Object) hr).oox$height();
            int y = provider.get(random, heightContext);
            walk(feature, mods, idx + 1, new int[]{pos[0], y, pos[2]}, gctx, generator, random, heightContext, consumer);
        } else if (mod instanceof BiomePlacementModifier) {
            RegistryEntry<Biome> biome = gctx.biomeAt(pos[0], pos[1], pos[2]);
            if (generator.getGenerationSettings(biome).isFeatureAllowed(feature)) {
                walk(feature, mods, idx + 1, pos, gctx, generator, random, heightContext, consumer);
            }
        }
    }
}
