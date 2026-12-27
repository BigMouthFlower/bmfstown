package com.bmf.bmfstown;

import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;

/** 光性角膜炎：本身不改实体属性，客户端的明亮白雾由 ViewportEvent 雾事件表现。 */
public final class PhotokeratitisEffect extends MobEffect {
    public PhotokeratitisEffect() {
        super(MobEffectCategory.HARMFUL, 0xFFFFFF);
    }
}
