package dev.oox.mixin;

import dev.oox.OreOutlineXray;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.network.packet.s2c.play.GameMessageS2CPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 拦截服务器回复的 /seed 消息，自动填入种子预测的 manualSeed。 */
@Mixin(ClientPlayNetworkHandler.class)
public class ClientPlayNetworkHandlerMixin {

    @Inject(method = "onGameMessage", at = @At("HEAD"))
    private void oox$onGameMessage(GameMessageS2CPacket packet, CallbackInfo ci) {
        try {
            OreOutlineXray.onChatMessage(packet.content().getString());
        } catch (Throwable ignored) {
        }
    }
}
