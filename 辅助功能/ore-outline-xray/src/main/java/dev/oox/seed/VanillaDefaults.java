package dev.oox.seed;

import net.minecraft.registry.BuiltinRegistries;
import net.minecraft.registry.RegistryEntryLookup;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.source.MultiNoiseBiomeSource;
import net.minecraft.world.biome.source.MultiNoiseBiomeSourceParameterList;
import net.minecraft.world.biome.source.MultiNoiseBiomeSourceParameterLists;
import net.minecraft.world.gen.chunk.ChunkGeneratorSettings;
import net.minecraft.world.gen.chunk.NoiseChunkGenerator;
import net.minecraft.world.gen.noise.NoiseConfig;

/**
 * 用内置原版注册表离线构造默认生成器（用于多人模式下的种子预测）。
 * 只对原版默认世界类型精确；自定义世界类型无法在客户端还原。
 */
public final class VanillaDefaults {

    private VanillaDefaults() {}

    public static SeedContextResolver.Context create(long seed, boolean nether) {
        RegistryWrapper.WrapperLookup lookup = BuiltinRegistries.createWrapperLookup();
        RegistryEntryLookup<ChunkGeneratorSettings> settingsLookup =
                lookup.getWrapperOrThrow(RegistryKeys.CHUNK_GENERATOR_SETTINGS);
        RegistryEntryLookup<MultiNoiseBiomeSourceParameterList> presetLookup =
                lookup.getWrapperOrThrow(RegistryKeys.MULTI_NOISE_BIOME_SOURCE_PARAMETER_LIST);

        RegistryEntry.Reference<ChunkGeneratorSettings> settings;
        MultiNoiseBiomeSource source;
        if (nether) {
            settings = settingsLookup.getOrThrow(ChunkGeneratorSettings.NETHER);
            source = MultiNoiseBiomeSource.create(presetLookup.getOrThrow(MultiNoiseBiomeSourceParameterLists.NETHER));
        } else {
            settings = settingsLookup.getOrThrow(ChunkGeneratorSettings.OVERWORLD);
            source = MultiNoiseBiomeSource.create(presetLookup.getOrThrow(MultiNoiseBiomeSourceParameterLists.OVERWORLD));
        }
        NoiseChunkGenerator generator = new NoiseChunkGenerator(source, settings);
        NoiseConfig noiseConfig = NoiseConfig.create(settings.value(),
                lookup.getWrapperOrThrow(RegistryKeys.NOISE_PARAMETERS), seed);
        return new SeedContextResolver.Context(seed, generator, noiseConfig, null, false, nether);
    }
}
