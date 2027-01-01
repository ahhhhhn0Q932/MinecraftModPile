package dev.geow.mixin;

import dev.geow.client.GeoClientState;
import dev.geow.client.GeoWorldSettingsScreen;
import dev.geow.world.GeoWorldParams;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.world.CreateWorldScreen;
import net.minecraft.client.gui.tab.GridScreenTab;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.GridWidget;
import net.minecraft.text.Text;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 在「创建新的世界」-「更多」标签页注入「地理世界设置…」按钮，并在点击创建世界时记录待写入参数。 */
@Mixin(CreateWorldScreen.class)
public abstract class CreateWorldScreenMixin {

    @Shadow private net.minecraft.client.gui.screen.world.WorldCreator worldCreator;

    @Inject(method = "init", at = @At("RETURN"))
    private void geow$afterInit(CallbackInfo ci) {
        CreateWorldScreen self = (CreateWorldScreen) (Object) this;
        // 直接在创建世界底部按钮行上方加一颗醒目的「地理世界设置」按钮
        int bx = self.width / 2 - 100;
        int by = self.height - 64;
        if (by < 40) return;
        ButtonWidget b = GeoWorldSettingsScreen.AnimButton.of(bx, by, 200, 22, Text.literal("🌍 地理世界设置（Geographic World）…"), btn -> {
            MinecraftClient.getInstance().setScreen(new GeoWorldSettingsScreen(self, GeoClientState.editingForNewWorld));
        });
        ((IScreenAccessor) self).geow$addDrawableOnly(b);
        ((IScreenAccessor) self).geow$addSelectableOnly(b);
    }

    @Inject(method = "createLevel", at = @At("HEAD"), remap = true)
    private void geow$beforeCreateLevel(CallbackInfo ci) {
        // 记下当前世界种子文本和开档参数，服务端启动后写入存档
        GeoWorldParams params = GeoClientState.editingForNewWorld;
        GeoWorldParams pending = GeoWorldParams.readNbt(params.toNbt());
        if (worldCreator != null) {
            String seedStr = worldCreator.getSeed();
            if (seedStr != null && !seedStr.trim().isEmpty()) {
                try { pending.worldSeed = Long.parseLong(seedStr.trim()); }
                catch (NumberFormatException e) { pending.worldSeed = seedStr.trim().hashCode(); }
            }
        }
        dev.geow.world.PendingWorldLock.stash(pending, worldCreator != null ? worldCreator.getWorldName() : "");
    }
}
