package dev.geow;

import dev.geow.command.GeowServerCommands;
import dev.geow.world.GeoWorldContext;
import dev.geow.world.GeoWorldParams;
import dev.geow.world.GeoWorldState;
import dev.geow.world.PendingWorldLock;
import dev.geow.worldgen.biome.GeoBiomeSource;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerWorldEvents;
import net.minecraft.world.World;

/** 主入口：参数 NBT 持久化锁定、网络同步、群系/生成器 Codec 注册与地理命令。 */
public class GeographicWorld implements ModInitializer {
    public static final String MOD_ID = "geographic_world";
    public static final String VERSION = "0.4.3";
    public static final org.slf4j.Logger LOGGER = LoggerFactoryHolder.LOG;

    private static final class LoggerFactoryHolder {
        static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger("GeographicWorld");
    }

    @Override
    public void onInitialize() {
        GeoConfig.loadOrCreate();
        GeoConfig c = GeoConfig.get();
        LOGGER.info("[GeographicWorld] v{} 已加载 | 默认 L={} 一年={}天 Y顶={}", VERSION, c.cycleL, c.yearDays, c.worldHeightTop);

        GeoWorldState.registerNetworking();
        ServerLifecycleEvents.SERVER_STARTING.register(dev.geow.weather.GeoWeatherField::bindServer);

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

        net.minecraft.registry.Registry.register(net.minecraft.registry.Registries.BIOME_SOURCE,
                new net.minecraft.util.Identifier(MOD_ID, "geographic"), GeoBiomeSource.CODEC);
        net.minecraft.registry.Registry.register(net.minecraft.registry.Registries.CHUNK_GENERATOR,
                new net.minecraft.util.Identifier(MOD_ID, "geographic"), dev.geow.worldgen.chunk.GeoChunkGenerator.CODEC);

        // 参数锁定 + 种子绑定必须在 OVERWORLD 创建（LOAD 事件，早于 prepareStartRegion 初始区块生成）时完成
        ServerWorldEvents.LOAD.register((server, world) -> {
            var biomeReg = server.getRegistryManager().get(net.minecraft.registry.RegistryKeys.BIOME);
            if (biomeReg != null) GeoBiomeSource.bindGlobalRegistry(biomeReg);
            if (world.getRegistryKey() == World.OVERWORLD) {
                GeoWorldParams stored = GeoWorldState.get(world);
                String sessionDir = server.getSavePath(net.minecraft.util.WorldSavePath.ROOT).getParent().getFileName().toString();
                String levelName = server.getSaveProperties().getLevelName();
                if (!stored.locked) {
                    PendingWorldLock.Pending match = PendingWorldLock.consumeForSession(sessionDir, levelName);
                    stored = GeoWorldState.lockForNewWorld(world, match != null ? match.params : GeoWorldParams.fromGlobalConfig());
                }
                PendingWorldLock.clearPending();
                GeoWorldContext.bindServerOverworld(world, stored);
                GeoBiomeSource.setWorldSeed(world.getSeed());
                GeoBiomeSource.setWorldOverrides(stored.cycleL, stored.spawnLatDeg);
                LOGGER.info("[GeographicWorld] 主世界参数已绑定：L={} spawnLat={} plateStrength={} landFraction={} seed={}",
                        stored.cycleL, stored.spawnLatDeg, stored.plateStrength, stored.landFraction, world.getSeed());
            } else {
                GeoWorldContext.bindWorld(world, null);
            }
        });

        dev.geow.worldgen.GeoWorldGenHooks.register();
        GeowServerCommands.register();
    }
}
