package dev.geow.client;

import dev.geow.world.GeoWorldParams;
import dev.geow.world.GeoWorldState;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

/** 客户端当前生效的世界地理参数（进服由服务端同步覆盖，单人时同时用于开档写入）。 */
public final class GeoClientState {
    private GeoClientState() {}

    private static GeoWorldParams active = null;
    private static volatile boolean geoGeneratorConfirmed = false;

    public static boolean isGeoGeneratorConfirmed() { return geoGeneratorConfirmed; }
    public static void markGeoGeneratorConfirmed(boolean v) { geoGeneratorConfirmed = v; }

    /** 开档界面正在编辑的参数（全局默认一份，开档时写入存档） */
    public static GeoWorldParams editingForNewWorld = GeoWorldParams.fromGlobalConfig();

    public static GeoWorldParams get() {
        return active != null ? active : GeoWorldParams.fromGlobalConfig();
    }

    public static GeoWorldParams getActiveOrNull() { return active; }

    public static void setSynced(GeoWorldParams p) { active = p; }

    public static void register() {
        ClientPlayNetworking.registerGlobalReceiver(GeoWorldState.S2C_SYNC_PARAMS, (client, handler, buf, responseSender) -> {
            var nbt = buf.readNbt();
            if (nbt == null) return;
            GeoWorldParams p = GeoWorldParams.readNbt(nbt);
            dev.geow.world.GeoWorldContext.bindServerOverworld(null, p);
            client.execute(() -> {
                active = p;
                // 同步包带上服务端世界种子，确保多人客户端天气与气候场种子与服务端一致
                dev.geow.world.GeoWorldContext.updateSyncedSeed(p.worldSeed, p);
            });
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> active = null);
    }
}
