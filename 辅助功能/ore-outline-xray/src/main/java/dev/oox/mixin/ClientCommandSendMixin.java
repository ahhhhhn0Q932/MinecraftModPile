package dev.oox.mixin;

import dev.oox.OreOutlineXray;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 拦截客户端发往服务端的命令（记录 /seed 查询时间，便于从回复中提取种子）。 */
@Mixin(ClientPlayNetworkHandler.class)
public class ClientCommandSendMixin {

    @Inject(method = "sendCommand", at = @At("HEAD"))
    private void oox$onSendCommand(String command, CallbackInfoReturnable<Boolean> cir) {
        try {
            OreOutlineXray.onCommandSent(command);
        } catch (Throwable ignored) {
        }
    }
}
