package dev.geow;

import dev.geow.command.GeowServerCommands;
import dev.geow.world.GeoWorldParams;
import dev.geow.world.GeoWorldState;
import dev.geow.world.PendingWorldLock;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 主入口：参数 NBT 持久化锁定、网络同步与地理命令。 */
public class GeographicWorld implements ModInitializer {
    public static final String MOD_ID = "geographic_world";
    public static final String VERSION = "0.4.1";
    public static final Logger LOGGER = LoggerFactory.getLogger("GeographicWorld");

    @Override
    public void onInitialize() {
        GeoConfig.loadOrCreate();
        GeoConfig c = GeoConfig.get();
        LOGGER.info("[GeographicWorld] v{} 已加载 | 默认 L={} 一年={}天 Y顶={}", VERSION, c.cycleL, c.yearDays, c.worldHeightTop);

        GeoWorldState.registerNetworking();
        ServerLifecycleEvents.SERVER_STARTING.register(dev.geow.weather.GeoWeatherField::bindServer);
        // 天气窗口按全球季节与雨带比例调节：夏季风季雨期更频繁，冬季副高季节偏干；雨强保持原版节拍
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (!GeoConfig.get().geoWeatherEnabled) return;
            if (server.getTicks() % 1200 != 0) return;
            var ow = server.getOverworld();
            if (ow == null) return;
            if (!(ow.getChunkManager().getChunkGenerator() instanceof dev.geow.worldgen.chunk.GeoChunkGenerator)) return;
            long tod = ow.getTimeOfDay();
            double doy = ((tod / 24000) % 96 + 96) % 96;
            double wetSeasonFactor = 0.65 + 0.35 * Math.sin(2 * Math.PI * doy / 96.0);
            Object props = ow.getLevelProperties();
            if (props instanceof net.minecraft.world.level.ServerWorldProperties swp && ow.isRaining()) {
                swp.setRainTime(Math.max(swp.getRainTime(), (int) (1800 * wetSeasonFactor)));
            }
        });

        // 注册地理群系源与区块生成器 Codec（走数据包/世界预设启用，原版预设完全不受影响）
        net.minecraft.registry.Registry.register(
                net.minecraft.registry.Registries.BIOME_SOURCE,
                new net.minecraft.util.Identifier(MOD_ID, "geographic"),
                dev.geow.worldgen.biome.GeoBiomeSource.CODEC);
        net.minecraft.registry.Registry.register(
                net.minecraft.registry.Registries.CHUNK_GENERATOR,
                new net.minecraft.util.Identifier(MOD_ID, "geographic"),
                dev.geow.worldgen.chunk.GeoChunkGenerator.CODEC);
        dev.geow.worldgen.GeoWorldGenHooks.register();
        GeowServerCommands.register();

        // 服务端完成所有世界加载后：若有新档待锁定参数则写入存档，并确保参数落盘持久化
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            var overworld = server.getOverworld();
            if (overworld == null) return;
            var psm = overworld.getPersistentStateManager();
            // 检测存档文件是否已经存在（区分「真·新世界」与「已有老存档」）
            java.io.File f = server.getSavePath(net.minecraft.util.WorldSavePath.ROOT).resolve("data/" + GeoWorldState.SAVE_KEY + ".dat").toFile();
            GeoWorldParams stored = GeoWorldState.get(overworld);
            boolean fileExisted = f.exists() || stored.worldSeed != 0L;

            PendingWorldLock.Pending pending = PendingWorldLock.pendingSnapshot();
            String sessionDir = server.getSavePath(net.minecraft.util.WorldSavePath.ROOT).getParent().getFileName().toString();
            String levelName = server.getSaveProperties().getLevelName();

            if (!fileExisted) {
                if (pending != null) {
                    GeoWorldState.lockForNewWorld(overworld, pending.params);
                } else {
                    GeoWorldState.lockForNewWorld(overworld, GeoWorldParams.fromGlobalConfig());
                }
            } else {
                // 老存档已锁定：把真实世界种子补齐（若首次补写）
                if (stored.worldSeed == 0L) {
                    stored.worldSeed = overworld.getSeed();
                    stored.markDirty();
                }
                LOGGER.info("[GeographicWorld] 从存档读取已锁定参数：L={} 出生纬度={} 一年={}天",
                        stored.cycleL, stored.spawnLatDeg, stored.yearDays);
            }
            PendingWorldLock.clearPending();

            // 进服同步所有在线玩家（首次启动时补发）
            for (var player : server.getPlayerManager().getPlayerList()) {
                GeoWorldState.syncToPlayer(player, GeoWorldState.get(overworld));
            }
        });
    }
}
