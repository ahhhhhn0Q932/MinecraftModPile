package dev.geow;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 《更地理的世界》主入口（服务端与客户端通用）。
 * Step 0：仅初始化配置与验证自检，不修改任何原版世界生成或物品注册。
 */
public class GeographicWorld implements ModInitializer {
    public static final String MOD_ID = "geographic_world";
    public static final Logger LOGGER = LoggerFactory.getLogger("GeographicWorld");

    @Override
    public void onInitialize() {
        GeoConfig.loadOrCreate();
        GeoConfig config = GeoConfig.get();
        LOGGER.info("[GeographicWorld] v{} 已加载 | 纬度周期 L={} | 一年天数={} | 高度档位 Y顶={} | 矿物富集={} | 物理风场={}",
                "0.0.1", config.cycleL, config.yearDays, config.worldHeightTop,
                config.oreGeoEnabled, config.physicalWindEnabled);
        // Step 0 仅做纯计算模型就绪声明：保持世界生成 100% 原版
    }

    /** 从命令/预设读取世界种子时使用的纯函数辅助（BiomeSource 内部不存种子，由外界传入）。 */
    public static double latitudeAt(double z, long worldSeedIgnoredByStep0) {
        return dev.geow.geo.LatitudeMath.latitudeDeg(z, GeoConfig.get().cycleL, GeoConfig.get().zOffset());
    }
}
