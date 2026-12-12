package com.bmf.bmfstown.chronicle;

import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.SkillType;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;

import java.util.UUID;

/**
 * 里程碑（v0.18）：把"一辈子就这一次"的事实同时写进个人经历与城镇纪事。
 *
 * <p>三个入口各自成对落账：
 * <ul>
 *   <li>{@link #joined}——正式入镇（同一镇民每镇首次加入才记，退镇重入不重复）；</li>
 *   <li>{@link #maxTier}——某技能首次练到最高段位（逐技能各记一次）；</li>
 *   <li>{@link #social}——两人初识 / 结友（双方各铭记一次、城镇一条）。</li>
 * </ul>
 *
 * <p><b>去重靠稳定 key</b>，不靠调用方节流：个人侧 {@code MemoryState.remember}
 * 与城镇侧 {@link Chronicle#add} 都按 key 幂等，所以重复调用不会产生第二条。
 * 老档里已经在镇的居民从未走过 {@link #joined}，因此不会被伪造一条"首次入镇"。
 */
public final class Milestones {

    /** 纪事类别：社交。 */
    public static final String KIND_SOCIAL = "社交";
    /** 纪事类别：成长。 */
    public static final String KIND_GROWTH = "成长";
    /** 纪事类别：城镇。 */
    public static final String KIND_TOWN = "城镇";

    private Milestones() {
    }

    /**
     * 正式入镇成功：同一镇民在同一镇只记一次。
     *
     * <p>调用点只放在"玩家把镇民分配到城镇"的成功分支上，不在读档 / 生成 /
     * 每 tick 扫描里调——老档已在镇者不该凭空多出一条首次入镇。
     */
    public static void joined(ServerLevel level, Resident resident) {
        if (level == null || resident == null) {
            return;
        }
        UUID townId = resident.getIdentity().townId();
        if (townId == null) {
            return;
        }
        Town town = TownSaveData.get(level).findTown(townId);
        if (town == null) {
            return;
        }
        String name = resident.getName().getString();
        if (resident.getIdentity().alreadyResidentBeforeChronicle(townId)) return;
        String personal = "加入了「" + town.name() + "」。";
        String fact = name + personal;
        // 个人侧：本人每镇一次；城镇侧：每个镇民各一条，key 必须带 UUID，
        // 否则同镇第二个人会被城镇去重吞掉。
        resident.remember("join:" + townId, TownCalendar.absoluteDay(level), personal);
        Chronicle.add(level, townId, "join:" + townId + ":" + resident.getUUID(),
                KIND_TOWN, fact, resident.getUUID(), null);
    }

    /**
     * 某技能首次练到最高段位：城镇与个人各记一条，按技能分别去重。
     */
    @Occurrence("growth.legendary")
    public static void maxTier(ServerLevel level, Resident resident, SkillType skill) {
        if (level == null || resident == null || skill == null) {
            return;
        }
        String name = resident.getName().getString();
        String skillName = skill.zhName();
        String personal = "把" + skillName + "练到了传奇。";
        resident.remember("skill-max:" + skill.getSerializedName(),
                TownCalendar.absoluteDay(level), personal);
        UUID townId = resident.getIdentity().townId();
        if (townId == null) {
            return;
        }
        // 城镇侧同样按人分条：同镇两个人先后满同一技能，各记一条。
        Chronicle.add(level, townId,
                "skill-max:" + skill.getSerializedName() + ":" + resident.getUUID(),
                KIND_GROWTH, name + personal, resident.getUUID(), null);
    }

    /**
     * 两人初识 / 结友：双方各铭记一次、城镇一条，并向本镇公告一次。
     * 包内投影；只有 {@link Friendships#record} 能决定本次交流是否达成。
     *
     * <p>用稳定排序的 UUID 组 key，所以 {@code social(a, b)} 与 {@code social(b, a)}
     * 是同一件事；初识与结友各占一个 key，先后发生互不覆盖。
     *
     * @param friends true = 结为朋友；false = 初次相识
     */
    static void social(ServerLevel level, Resident a, Resident b, boolean friends) {
        if (level == null || a == null || b == null || a == b) {
            return;
        }
        UUID townId = a.getIdentity().townId();
        if (townId == null || !townId.equals(b.getIdentity().townId())) {
            return; // 不同镇/无镇不构成"本镇纪事"
        }
        // 稳定排序：谁的 UUID 小谁在前，保证 a/b 互换得到同一个 key。
        Resident first = compareUuid(a.getUUID(), b.getUUID()) <= 0 ? a : b;
        Resident second = first == a ? b : a;
        String firstName = first.getName().getString();
        String secondName = second.getName().getString();
        String personal = friends
                ? firstName + "和" + secondName + "结为朋友。"
                : firstName + "和" + secondName + "初次相识。";
        String key = "social:" + (friends ? "friend" : "first")
                + ":" + first.getUUID() + ":" + second.getUUID();

        long day = TownCalendar.absoluteDay(level);
        first.remember(key, day, personal);
        second.remember(key, day, personal);
        if (Chronicle.add(level, townId, key, KIND_SOCIAL, personal,
                first.getUUID(), second.getUUID())) {
            announce(level, townId, "【社交】" + personal);
        }
    }

    // ==========================================================
    //  公告（与 UnlockNotices 同口径：只发给本镇相关玩家，每条一次）
    // ==========================================================

    private static void announce(ServerLevel level, UUID townId, String text) {
        Town town = TownSaveData.get(level).findTown(townId);
        if (town == null) {
            return;
        }
        Component message = Component.literal(text).withStyle(ChatFormatting.GRAY);
        for (ServerLevel dimension : level.getServer().getAllLevels()) {
            for (ServerPlayer player : dimension.players()) {
                if (town.members().containsKey(player.getUUID())
                        || player.getUUID().equals(town.ownerId())
                        || (town.dimension().equals(dimension.dimension().location().toString())
                        && town.contains(player.blockPosition()))) {
                    player.displayClientMessage(message, false);
                    player.playNotifySound(SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS,
                            0.8F, 1.0F);
                }
            }
        }
    }

    private static int compareUuid(UUID a, UUID b) {
        int high = Long.compare(a.getMostSignificantBits(), b.getMostSignificantBits());
        return high != 0 ? high : Long.compare(a.getLeastSignificantBits(), b.getLeastSignificantBits());
    }
}
