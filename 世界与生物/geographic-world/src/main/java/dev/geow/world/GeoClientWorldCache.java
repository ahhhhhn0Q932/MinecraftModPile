package dev.geow.world;

/** 读取当前世界已锁定参数的统一入口（客户端优先取同步值，服务端优先取存档值）。 */
public final class GeoClientWorldCache {
    private GeoClientWorldCache() {}
    public static GeoWorldParams paramsForCurrentWorld() {
        return dev.geow.client.GeoClientState.get();
    }
}
