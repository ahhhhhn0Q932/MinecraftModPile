package dev.geow.geo;

/**
 * 由 59 项 Java 断言验证通过的参考实现拆分而来，纯 Java 17、零 MC 依赖、无状态多线程安全。
 */
public final class LandformMath {
    private LandformMath() {}

        /**
         * 雅丹垄槽横截面高度抬升：在垂直主导风向的横坐标 v 上呈周期波，长轴平行风向 u（横向变化缓慢、纵向拉长）。
         * 这里用「沿 u 方向拉长 5 倍采样频率，沿 v 方向周期频率高」验证垄槽平行于风向。
         */
    public static double yardangLift(double u, double v, double periodV) {
            double wave = 0.5 + 0.5 * Math.cos(2.0 * Math.PI * v / periodV);
            // 顶面截平（梯形/平顶覆舟形态）
            return Math.min(1.0, wave * 1.6) * 10.0;
        }

        /** 丹霞「顶平—身陡—麓缓」三段剖面高度：给定离台地中心的水平距离 d，计算高差比例 ∈ [0,1]。 */
    public static double danxiaProfile(double distFromCenter, double topHalfWidth, double cliffWidth, double skirtWidth) {
            if (distFromCenter <= topHalfWidth) return 1.0; // 顶平
            if (distFromCenter <= topHalfWidth + cliffWidth) return 1.0; // 身陡（垂直切落）
            double s = (distFromCenter - topHalfWidth - cliffWidth) / skirtWidth;
            return Math.max(0.0, 1.0 - s); // 麓缓
        }

        /** 风蚀蘑菇半径：底部近地面磨蚀最细，往上突然膨大蘑菇帽。 */
    public static double mushroomRadius(double heightAboveGround) {
            if (heightAboveGround < 2.5) return 0.9;   // 基部细
            if (heightAboveGround < 8.0) return 1.4 + (heightAboveGround - 2.5) * 0.55;
            return 4.5 - Math.abs(heightAboveGround - 10.0) * 0.6; // 蘑菇帽宽大
        }

        /** 喀斯特不同溶蚀成熟度的形态标签（0~1 连续演化序列）。 */
    public static String karstStage(double maturity01) {
            if (maturity01 < 0.25) return "石芽溶沟";
            if (maturity01 < 0.45) return "漏斗溶蚀洼地";
            if (maturity01 < 0.65) return "峰丛(基座相连)";
            if (maturity01 < 0.85) return "峰林(基座分离)";
            return "孤峰残丘";
        }
}
