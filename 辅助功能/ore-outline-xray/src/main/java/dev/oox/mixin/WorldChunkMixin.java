package dev.oox.mixin;

import dev.oox.OreOutlineXray;
import net.minecraft.block.BlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.chunk.WorldChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 监听客户端区块内方块状态变化，用于挖掉矿石后立即消框与墓碑记录。 */
@Mixin(WorldChunk.class)
public abstract class WorldChunkMixin {

    @Inject(method = "setBlockState", at = @At("RETURN"))
    private void oox$onSetBlockState(BlockPos pos, BlockState state, boolean moved,
                                     CallbackInfoReturnable<BlockState> cir) {
        BlockState old = cir.getReturnValue();
        if (old == null) return;
        if (old.getBlock() == state.getBlock()) return;
        try {
            OreOutlineXray.onBlockChanged(pos, old, state);
        } catch (Throwable ignored) {
        }
    }
}
