package dev.oox.mixin;

import java.util.List;
import java.util.function.Supplier;
import net.minecraft.world.gen.chunk.ChunkGenerator;
import net.minecraft.world.gen.feature.util.PlacedFeatureIndexer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ChunkGenerator.class)
public interface ChunkGeneratorAccessor {
    @Accessor("indexedFeaturesListSupplier")
    Supplier<List<PlacedFeatureIndexer.IndexedFeatures>> oox$indexedFeatures();
}
