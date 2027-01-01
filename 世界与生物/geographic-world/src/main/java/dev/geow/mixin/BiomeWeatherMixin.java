package dev.geow.mixin;

import dev.geow.weather.GeoWeatherField;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 逐列降水类型（RAIN/SNOW/NONE）接管：仅作用于更地理主世界，绝不全局覆盖 hasPrecipitation 或 isCold
 * （保持雪傀儡固有冷判定与原版世界沙漠/恶地行为 100% 不变）。
 */
@Mixin(Biome.class)
public class BiomeWeatherMixin {
    @Inject(method = "getPrecipitation", at = @At("HEAD"), cancellable = true)
    private void geow$getPrecipitation(BlockPos pos, CallbackInfoReturnable<Biome.Precipitation> ci) {
        net.minecraft.world.World w = GeoWeatherField.resolveWorld();
        if (w == null || !GeoWeatherField.isGeoWeather(w)) return;
        var st = GeoWeatherField.at(w, pos);
        ci.setReturnValue(!st.raining() ? Biome.Precipitation.NONE : (st.snow() ? Biome.Precipitation.SNOW : Biome.Precipitation.RAIN));
    }
}
