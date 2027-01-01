package dev.geow.world;

import dev.geow.GeographicWorld;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Identifier;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;

/** 管理存档内锁定的地理参数（PersistentState），并在玩家进服/换维度时把参数 NBT 同步给客户端。 */
public final class GeoWorldState {
    private GeoWorldState() {}

    public static final String SAVE_KEY = "geographic_world";
    public static final Identifier S2C_SYNC_PARAMS = new Identifier(GeographicWorld.MOD_ID, "sync_world_params");

    public static GeoWorldParams get(ServerWorld world) {
        if (world == null) return GeoWorldParams.createDefault();
        GeoWorldParams p = world.getPersistentStateManager().getOrCreate(
                GeoWorldParams::readNbt,
                GeoWorldParams::createDefault,
                SAVE_KEY);
        // 兼容历史存档：worldSeed 非 0（曾在旧版写入过种子）即视为已锁定，避免升级后被覆盖
        if (!p.locked && p.worldSeed != 0L) {
            p.locked = true; p.markDirty();
        }
        return p;
    }

    /** 新建世界时调用：若已 locked=true 则绝不覆盖（保护老存档）；返回当前生效参数。 */
    public static GeoWorldParams lockForNewWorld(ServerWorld overworld, GeoWorldParams params) {
        GeoWorldParams p = get(overworld);
        if (!p.locked) {
            p.cycleL = params.cycleL;
            p.spawnLatDeg = params.spawnLatDeg;
            p.yearDays = params.yearDays;
            p.obliquityDeg = params.obliquityDeg;
            p.lonCycleL = params.lonCycleL;
            p.worldHeightTop = params.worldHeightTop;
            p.plateStrength = params.plateStrength;
            p.landFraction = params.landFraction;
            p.physicalWindEnabled = params.physicalWindEnabled;
            p.oreGeoEnabled = params.oreGeoEnabled;
            p.worldSeed = overworld.getSeed();
            p.locked = true;
            p.markDirty();
            overworld.getPersistentStateManager().save();
            GeographicWorld.LOGGER.info("[GeographicWorld] 世界地理参数已写入存档锁定：L={} 出生纬度={} 一年={}天 山系强度={} 陆地比例={} 种子={}",
                    p.cycleL, p.spawnLatDeg, p.yearDays, p.plateStrength, p.landFraction, p.worldSeed);
        }
        return p;
    }

    public static void syncToPlayer(ServerPlayerEntity player, GeoWorldParams p) {
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeNbt(p.toNbt());
        ServerPlayNetworking.send(player, S2C_SYNC_PARAMS, buf);
    }

    public static void registerNetworking() {
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            ServerWorld ow = server.getOverworld();
            if (ow != null) syncToPlayer(handler.player, get(ow));
        });
    }

    public static MinecraftServer serverFrom(WorldRefHolder h) { return null; }

    public static final class WorldRefHolder {}
}
