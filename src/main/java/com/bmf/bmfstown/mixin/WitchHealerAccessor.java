package com.bmf.bmfstown.mixin;

import net.minecraft.world.entity.ai.goal.target.NearestHealableRaiderTargetGoal;
import net.minecraft.world.entity.monster.Witch;
import net.minecraft.world.entity.raid.Raider;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
@Mixin(Witch.class)
public interface WitchHealerAccessor {
    @Accessor("healRaidersGoal") NearestHealableRaiderTargetGoal<Raider> bmfstown$getHealer();
    @Accessor("healRaidersGoal") void bmfstown$setHealer(NearestHealableRaiderTargetGoal<Raider> goal);
}
