package dev.geow.mixin;

import dev.geow.weather.GeoWeatherField;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.Heightmap;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(World.class)
public abstract class WorldWeatherMixin {
    @Inject(method = "hasRain", at = @At("HEAD"), cancellable = true)
    private void geow$hasRain(BlockPos pos, CallbackInfoReturnable<Boolean> ci) {
        World self = (World) (Object) this;
        if (!GeoWeatherField.isGeoWeather(self)) return;
        var st = GeoWeatherField.at(self, pos);
        if (!st.raining() || st.snow()) { ci.setReturnValue(false); return; }
        // 原版遮挡判断：上方无遮挡且露天高度不高于当前位置
        if (!self.isSkyVisible(pos)) { ci.setReturnValue(false); return; }
        int topY = self.getTopPosition(Heightmap.Type.MOTION_BLOCKING, pos).getY();
        ci.setReturnValue(topY <= pos.getY());
    }
}
