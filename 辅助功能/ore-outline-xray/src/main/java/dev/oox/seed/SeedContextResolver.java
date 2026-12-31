package dev.oox.seed;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.registry.DynamicRegistryManager;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.world.World;
import net.minecraft.world.gen.chunk.ChunkGenerator;
import net.minecraft.world.gen.noise.NoiseConfig;
import org.jetbrains.annotations.Nullable;

/**
 * 种子预测所需「真实世界生成上下文」的解析器。
 *
 * 单人/局域网集成服务端：直接读取集成服务端的 WorldSeed、ChunkGenerator、NoiseConfig、
 * DynamicRegistryManager —— 这是 100% 精确的来源。
 * 多人服务器：客户端只有静态注册表 + 服务端同步的 BIOME/DIMENSION_TYPE，
 * 拿不到 PLACED_FEATURE / CHUNK_GENERATOR_SETTINGS / NOISE_PARAMETERS。
 * 因此多人模式下用「内置原版默认注册表」构造一个与原版默认超平坦无关的默认 Overworld
 * 生成器（只针对原版默认世界类型），并用用户在命令里手动输入的种子。
 */
public final class SeedContextResolver {

    /** 解析结果：一次准备好的预测上下文，线程安全只读。 */
    public static final class Context {
        public final long seed;
        public final ChunkGenerator generator;
        public final NoiseConfig noiseConfig;
        public final DynamicRegistryManager registryManager;
        /** 是否来自集成服务端真实生成器。 */
        public final boolean authentic;
        /** 维度：OVERWORLD / THE_NETHER。 */
        public final boolean nether;

        public Context(long seed, ChunkGenerator generator, NoiseConfig noiseConfig,
                       DynamicRegistryManager registryManager, boolean authentic, boolean nether) {
            this.seed = seed;
            this.generator = generator;
            this.noiseConfig = noiseConfig;
            this.registryManager = registryManager;
            this.authentic = authentic;
            this.nether = nether;
        }
    }

    private SeedContextResolver() {}

    @Nullable
    private static ServerWorld serverWorld(MinecraftClient client) {
        MinecraftServer server = client.getServer();
        if (server == null || client.world == null) return null;
        return server.getWorld(client.world.getRegistryKey());
    }

    /**
     * 单人：集成服务端可用，取真实生成器与注册表。
     * @return 非 null 表示成功；null 表示当前不是单人/局域网主机环境。
     */
    @Nullable
    public static Context fromIntegratedServer(MinecraftClient client) {
        ServerWorld sw = serverWorld(client);
        if (sw == null) return null;
        try {
            ChunkGenerator gen = sw.getChunkManager().getChunkGenerator();
            NoiseConfig noise = sw.getChunkManager().getNoiseConfig();
            if (gen == null || noise == null) return null;
            return new Context(sw.getSeed(), gen, noise, sw.getRegistryManager(), true, isNether(sw));
        } catch (Throwable t) {
            return null;
        }
    }

    private static boolean isNether(ServerWorld sw) {
        return World.NETHER.equals(sw.getRegistryKey());
    }

    /**
     * 多人：用内置原版注册表（BuiltinRegistries）构造默认 Overworld 生成器，配合手动种子。
     * 只对原版默认世界类型精确；自定义世界类型/数据包生成器无法在客户端还原。
     * @return 构造成功返回 Context，失败返回 null（网络/环境问题）。
     */
    @Nullable
    public static Context fromVanillaDefaults(long seed, boolean nether) {
        try {
            return VanillaDefaults.create(seed, nether);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 当前是否多人（非集成服务端）。 */
    public static boolean isMultiplayer(MinecraftClient client) {
        return serverWorld(client) == null && client.getNetworkHandler() != null;
    }

    /** 客户端网络处理器（仅用于判断是否多人连接）。 */
    @Nullable
    public static ClientPlayNetworkHandler networkHandler(MinecraftClient client) {
        return client.getNetworkHandler();
    }
}
