package dev.geow.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.geow.GeoConfig;
import dev.geow.world.GeoWorldContext;
import java.util.stream.Stream;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.random.Random;
import net.minecraft.world.gen.feature.PlacedFeature;
import net.minecraft.world.gen.feature.FeaturePlacementContext;
import net.minecraft.world.gen.placementmodifier.PlacementModifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 矿物地理富集「链尾过滤」（Step 4 接线落地，用 @WrapOperation 包装原版 placement modifier 位置流）：
 * - 仅在「更地理世界」且 GeoConfig.oreGeoEnabled=true 时对矿物特征的位置流做确定性过滤（不额外消耗前置 RNG）；
 * - 造山带/碰撞挤压区（板块解析高度高的山脉核心）铜/铁/金富集概率保留更高，平原与深海盆地下调保留率；
 * - 关闭开关时直接原样返回 Stream，输出与原版 100% 一致。
 */
@Mixin(PlacedFeature.class)
public abstract class PlacedFeatureOreGeoMixin {
    @WrapOperation(method = "method_39649", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/gen/placementmodifier/PlacementModifier;getPositions(Lnet/minecraft/world/gen/feature/FeaturePlacementContext;Lnet/minecraft/util/math/random/Random;Lnet/minecraft/util/math/BlockPos;)Ljava/util/stream/Stream;"))
    private static Stream<BlockPos> geow$wrapModifierPositions(PlacementModifier modifier, FeaturePlacementContext context,
                                                               Random random, BlockPos pos, Operation<Stream<BlockPos>> original) {
        Stream<BlockPos> vanilla = original.call(modifier, context, random, pos);
        if (context == null) return vanilla;
        if (!GeoWorldContext.params().oreGeoEnabled) return vanilla;
        var w = context.getWorld();
        if (w == null || !(context.getChunkGenerator() instanceof dev.geow.worldgen.chunk.GeoChunkGenerator)) return vanilla;

        // 只对最后一个 placement modifier（链尾，通常含 BiomeFilter）做过滤，保证「矿种身份由特征决定、本处只做空间富集」
        var pfOpt = context.getPlacedFeature();
        if (pfOpt.isPresent() && !pfOpt.get().placementModifiers().isEmpty()) {
            PlacementModifier last = pfOpt.get().placementModifiers().get(pfOpt.get().placementModifiers().size() - 1);
            if (modifier != last) return vanilla;
        }

        long seed = GeoWorldContext.seed();
        if (seed == Long.MIN_VALUE) seed = context.getWorld().getSeed();
        var wp = GeoWorldContext.params();
        // 预先取区块中心高度作为造山带强度指标（一次解析高度表即可，避免逐位置调用）
        int minY = context.getBottomY(), maxY = GeoWorldContext.maxYParam();
        int[] hs = dev.geow.worldgen.chunk.GeoChunkGenerator.heightMapForStatic(
                new net.minecraft.util.math.ChunkPos(pos.getX() >> 4, pos.getZ() >> 4), seed, minY + 6, maxY);
        int chunkAvgH = 0; for (int h : hs) chunkAvgH += h; chunkAvgH /= hs.length;

        // 确定性空间哈希门控（禁用 random.nextFloat 防破坏原版 RNG 序列）：按 (x,z) 哈希值与富集保留率比较
        final long fseed = seed;
        final double mountainFactor = Math.max(0.2, Math.min(1.0, (chunkAvgH - 70.0) / 140.0)); // 70格=0.2, 210格=1.0
        return vanilla.filter(bp -> {
            double roll = dev.geow.geo.GeoHashes.hashUnit(bp.getX(), bp.getZ(), fseed, 8801L);
            return roll < (0.35 + 0.65 * mountainFactor);
        });
    }
}
