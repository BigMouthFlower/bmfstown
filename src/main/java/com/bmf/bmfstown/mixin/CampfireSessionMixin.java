package com.bmf.bmfstown.mixin;

import com.bmf.bmfstown.leisure.SeatPresence;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.CampfireBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** LevelChunk 更新同一方块实体的状态；仅在服务端火熄灭时断开旧片段，不改写状态。 */
@Mixin(BlockEntity.class)
abstract class CampfireSessionMixin {
    @Inject(method = "setBlockState", at = @At("TAIL"))
    private void bmfstown$endFireSession(BlockState state, CallbackInfo ci) {
        if ((Object) this instanceof CampfireBlockEntity fire && fire.getLevel() instanceof ServerLevel
                && !CampfireBlock.isLitCampfire(state)) SeatPresence.invalidate(fire);
    }
}
