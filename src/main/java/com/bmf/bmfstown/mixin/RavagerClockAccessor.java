package com.bmf.bmfstown.mixin;

import net.minecraft.world.entity.monster.Ravager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** 盾反眩晕和延迟吼击在原版 aiStep 计时，移除攻击目标并不能停止它们。 */
@Mixin(Ravager.class)
public interface RavagerClockAccessor {
    @Accessor("stunnedTick") void bmfstown$setStun(int ticks);
    @Accessor("roarTick") void bmfstown$setRoar(int ticks);
}
