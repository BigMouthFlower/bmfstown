package com.bmf.bmfstown.material;

import com.bmf.bmfstown.entity.domain.EventSpec;
import com.bmf.bmfstown.entity.domain.EventSpecs;
import com.bmf.bmfstown.entity.domain.EventType;
import net.minecraft.world.InteractionHand;

/** 石匠发现材料与开始装饰的表现；挥手不代表装饰工作成功。 */
public final class MasonReactions {
    private MasonReactions() {}

    public static void declare(EventSpecs.Registry registry) {
        // 每镇、每个材料家族解锁一次；开口成功后才执行解锁。
        registry.register(new EventSpec(EventType.MASON_MATERIAL_DISCOVERY)
                .openingBubble("dialog.bmfstown.mason.material_discovery"));
        registry.register(new EventSpec(EventType.MASON_DECORATION_SWING)
                .presentation(resident -> resident.swing(InteractionHand.MAIN_HAND)));
    }
}
