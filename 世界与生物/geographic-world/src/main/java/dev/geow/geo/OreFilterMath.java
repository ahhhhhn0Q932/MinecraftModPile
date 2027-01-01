package dev.geow.geo;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * 由 59 项 Java 断言验证通过的参考实现拆分而来，纯 Java 17、零 MC 依赖、无状态多线程安全。
 */
public final class OreFilterMath {
    private OreFilterMath() {}

        /**
         * 模拟原版 PlacedFeature 位置链：在链尾加地理过滤器时，只对已经产出的位置流做 Predicate 筛选，
         * 不额外消耗前置 RNG。关闭过滤器时 predicate 恒真 → 输出与原版 100% 一致。
         */
    public static List<Integer> applyOreChainTailFilter(List<Integer> vanillaPositions, Predicate<Integer> geoFilterOrNull) {
            if (geoFilterOrNull == null) return new ArrayList<>(vanillaPositions);
            List<Integer> out = new ArrayList<>();
            for (int p : vanillaPositions) if (geoFilterOrNull.test(p)) out.add(p);
            return out;
        }

    public static <T> List<T> filterChainTail(List<T> vanillaList, Predicate<T> geoFilter) {
        if (geoFilter == null) return new ArrayList<>(vanillaList);
        List<T> out = new ArrayList<>(vanillaList.size());
        for (T p : vanillaList) if (geoFilter.test(p)) out.add(p);
        return out;
    }
}
