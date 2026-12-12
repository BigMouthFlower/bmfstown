package com.bmf.bmfstown.chronicle;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.Resident;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;

import java.util.UUID;

/**
 * 镇志的死亡条目：只记真正发生的镇民死亡。
 *
 * <p>挂在 {@link LivingDeathEvent} 而不是死亡结算之后——那一刻实体还在，
 * 名字与所属城镇都读得到（同 {@code GraveyardData} 的理由）。被取消的死亡
 * 事件不算数（复活/拦截类逻辑），所以取最低优先级并在入口复查 {@code isCanceled}。
 *
 * <p>外镇访客不属于本镇，不记；未入镇的过客 {@code townId} 为 null，自然也不记。
 * 以死者 UUID 作镇志键，同一个人同镇只留一条。
 */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class ChronicleDeaths {

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onLivingDeath(LivingDeathEvent event) {
        if (event.isCanceled()) {
            return; // 取消的死亡不是事实
        }
        if (!(event.getEntity() instanceof Resident dead)
                || !(dead.level() instanceof ServerLevel level)) {
            return;
        }
        if (dead.getIdentity().isForeignVisitor()) {
            return; // 访客是别镇的人，不记进本镇镇志
        }
        UUID townId = dead.getIdentity().townId();
        if (townId == null) {
            return; // 过客：不属于任何城镇
        }
        String name = dead.getName().getString();
        Chronicle.add(level, townId, "death:" + dead.getUUID(), "城镇",
                "镇民「" + name + "」去世了", dead.getUUID(), null);
        FriendLosses.onDeath(level, townId, dead.getUUID(), name);
    }

    private ChronicleDeaths() {
    }
}
