package com.bmf.bmfstown.chronicle;

import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.entity.Resident;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.server.level.ServerLevel;

import java.util.UUID;

/**
 * 镇志的死亡条目：只记真正发生的镇民死亡。
 *
 * <p>死亡确认后、实体移除前调用：名字与所属城镇都读得到；被取消的死亡不会进入。
 * <p>外镇访客不属于本镇，不记；未入镇的过客 {@code townId} 为 null，自然也不记。
 * 以死者 UUID 作镇志键，同一个人同镇只留一条。
 */
public final class ChronicleDeaths {

    @Occurrence(value = "life.death.history", topic = "life.death")
    public static void onLivingDeath(LivingEntity victim) {
        if (!(victim instanceof Resident dead)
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
