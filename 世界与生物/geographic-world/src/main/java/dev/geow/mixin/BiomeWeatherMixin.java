package dev.geow.mixin;

import dev.geow.weather.GeoWeatherField;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldView;
import net.minecraft.world.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Biome.class)
public class BiomeWeatherMixin {
    @Inject(method = "hasPrecipitation", at = @At("HEAD"), cancellable = true)
    private void geow$hasPrecipitation(CallbackInfoReturnable<Boolean> ci) {
        if (GeoWeatherField.enabled()) ci.setReturnValue(true); // 由 getPrecipitation 逐列决定 NONE/RAIN/SNOW
    }

    @Inject(method = "getPrecipitation", at = @At("HEAD"), cancellable = true)
    private void geow$getPrecipitation(BlockPos pos, CallbackInfoReturnable<Biome.Precipitation> ci) {
        // 注意 Biome.getPrecipitation 没有 World 引用，用 MinecraftServer 主世界或客户端当前世界判断
        net.minecraft.world.World w = dev.geow.weather.GeoWeatherField.resolveWorld();
        if (w == null || !GeoWeatherField.isGeoWeather(w)) return;
        var st = GeoWeatherField.at(w, pos);
        ci.setReturnValue(!st.raining() ? Biome.Precipitation.NONE : (st.snow() ? Biome.Precipitation.SNOW : Biome.Precipitation.RAIN));
    }

    @Inject(method = "isCold", at = @At("HEAD"), cancellable = true)
    private void geow$isCold(BlockPos pos, CallbackInfoReturnable<Boolean> ci) {
        net.minecraft.world.World w = dev.geow.weather.GeoWeatherField.resolveWorld();
        if (w == null || !GeoWeatherField.isGeoWeather(w)) return;
        ci.setReturnValue(GeoWeatherField.at(w, pos).snow());
    }
}
