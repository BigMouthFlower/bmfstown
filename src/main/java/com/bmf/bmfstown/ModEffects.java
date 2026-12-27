package com.bmf.bmfstown;

import net.minecraft.world.effect.MobEffect;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/** 新开局物品与效果注册。白色种子暂时不做配方，只由登录赠礼发放。 */
public final class ModEffects {
    public static final DeferredRegister<MobEffect> EFFECTS =
            DeferredRegister.create(net.minecraft.core.registries.Registries.MOB_EFFECT, BmfTown.MOD_ID);

    public static final DeferredHolder<MobEffect, MobEffect> PHOTOKERATITIS =
            EFFECTS.register("photokeratitis", PhotokeratitisEffect::new);

    private ModEffects() {}

    public static void register(IEventBus modEventBus) {
        EFFECTS.register(modEventBus);
    }
}
