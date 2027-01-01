package com.bmf.bmfstown.chronicle;

import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.MemoryState;
import com.bmf.bmfstown.entity.domain.PreferenceView;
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
 * 里程碑：把重要事实写进个人经历，公共里程碑另记城镇纪事。
 *
 * <p>主要入口：
 * <ul>
 *   <li>{@link #joined}——正式入镇（同一镇民每镇首次加入才记，退镇重入不重复）；</li>
 *   <li>{@link #maxTier}——某技能首次练到最高段位（逐技能各记一次）；</li>
 *   <li>{@link #social}——初识和结友均由双方铭记，只有结友记入镇史并公告。</li>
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
        String departure = com.bmf.bmfstown.town.Wanderers.settlementDepartureName(level,resident);
        String personal = departure.isBlank()?"加入了「" + town.name() + "」。":
                "从「"+departure+"」迁来，在「"+town.name()+"」定居。";
        String fact = name + personal;
        // 个人侧：本人每镇一次；城镇侧：每个镇民各一条，key 必须带 UUID，
        // 否则同镇第二个人会被城镇去重吞掉。
        remember(level, resident, null, "join:" + townId, TownCalendar.absoluteDay(level), personal, 0, 0);
        Chronicle.addLocalizedNamed(level, townId, "join:" + townId + ":" + resident.getUUID(),
                KIND_TOWN, fact, resident.getUUID(), name, null, "", java.util.List.of(),
                departure.isBlank()?"chronicle.bmfstown.foreign.resident_joined":"chronicle.bmfstown.foreign.migrant_joined",
                departure.isBlank()?java.util.List.of(name,town.name()):java.util.List.of(name,town.name(),departure));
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
        remember(level, resident, null, "skill-max:" + skill.getSerializedName(),
                TownCalendar.absoluteDay(level), personal, 0, 0);
        UUID townId = resident.getIdentity().townId();
        if (townId == null) {
            return;
        }
        // 城镇侧同样按人分条：同镇两个人先后满同一技能，各记一条。
        Chronicle.addLocalizedNamed(level, townId, "skill-max:" + skill.getSerializedName() + ":" + resident.getUUID(),
                KIND_GROWTH, name + personal, resident.getUUID(), name, null, "", java.util.List.of(),
                "chronicle.bmfstown.local.legendary", java.util.List.of(name, "skill.bmfstown." + skill.getSerializedName(), skillName));
    }

    /**
     * 双方各铭记一次。初识为个人经历；正式结友以新增镇史为唯一公告条件。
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
        UUID townId = Friendships.meetingTown(a);
        if (!Friendships.compatible(a, b)) {
            return; // 不同镇/无镇不构成"本镇纪事"
        }
        // 稳定排序：谁的 UUID 小谁在前，保证 a/b 互换得到同一个 key。
        Resident first = compareUuid(Friendships.socialId(a), Friendships.socialId(b)) <= 0 ? a : b;
        Resident second = first == a ? b : a;
        String firstName = first.getName().getString();
        String secondName = second.getName().getString();
        String personal = friends
                ? firstName + "和" + secondName + "结为朋友。"
                : firstName + "和" + secondName + "初次相识。";
        String key = "social:" + (friends ? "friend" : "first")
                + ":" + Friendships.socialId(first) + ":" + Friendships.socialId(second);

        long day = TownCalendar.absoluteDay(level);
        remember(level, first, second, key, day, personal, 0, 0);
        remember(level, second, first, key, day, personal, 0, 0);
        if (friends && Chronicle.addLocalizedNamed(level, townId, key, KIND_SOCIAL, personal,
                Friendships.socialId(first), firstName, Friendships.socialId(second), secondName, java.util.List.of(),
                "chronicle.bmfstown.local.friendship", java.util.List.of(firstName, secondName))) {
            announce(level, townId, Component.translatable("chronicle.bmfstown.local.friendship", firstName, secondName));
        }
    }

    /** 亲密与共同习惯是个人经历，不写镇史、发公告或反向改变关系。 */
    static void closeFriends(ServerLevel level, Resident a, Resident b) {
        privateStory(level, a, b, "close", "成为亲密朋友。", 0, 0);
    }

    static void sharedActivity(ServerLevel level, Resident a, Resident b, String activity, int count, int days) {
        if (days < 1 || count < days) return;
        String action = switch (activity) {
            case "sparring" -> "切磋过好几回。";
            case "teaching" -> "有过几回授课和听课的经历。";
            case "shared_meal" -> "曾多次同桌用餐。";
            default -> null;
        };
        if (action == null) return;
        privateStory(level, a, b, "habit:" + activity, action, count, days);
    }

    private static String conversationEvent(Friendships.Venue venue, PreferenceView interest) {
        if (interest != null) return "habit:like:" + interest.id();
        return switch (venue) {
            case PLAZA -> "habit:plaza";
            case TAVERN -> "habit:tavern";
            case CAMPFIRE -> "habit:campfire";
        };
    }

    private static String privateKey(String event, UUID first, UUID second) {
        return "social:" + event + ":" + first + ":" + second;
    }

    static boolean alreadyShared(Resident a, Resident b, Friendships.Venue venue, PreferenceView interest) {
        var pair = Friendships.Pair.of(Friendships.socialId(a), Friendships.socialId(b));
        String key = privateKey(conversationEvent(venue, interest), pair.low(), pair.high());
        return a.getMemoryState().hasExperience(key) && b.getMemoryState().hasExperience(key);
    }

    @Occurrence(value = "social.conversation.habit", topic = "social.exchange")
    static void sharedConversation(ServerLevel level, Resident a, Resident b, Friendships.Venue venue,
                                   PreferenceView interest, int count, int days) {
        String action = interest != null ? "聊起过彼此的爱好。" : switch (venue) {
            case PLAZA -> "在广场上聊过好几回。";
            case TAVERN -> "在酒馆里聊过好几回。";
            case CAMPFIRE -> "坐在营火旁聊过好几回。";
        };
        privateStory(level, a, b, conversationEvent(venue, interest), action, count, days, interest);
    }

    private static void privateStory(ServerLevel level, Resident a, Resident b, String event,
                                     String action, int count, int days) {
        privateStory(level, a, b, event, action, count, days, null);
    }

    private static void privateStory(ServerLevel level, Resident a, Resident b, String event,
                                     String action, int count, int days, PreferenceView interest) {
        if (!Friendships.compatible(a, b)) return;
        Resident first = Friendships.socialId(a).compareTo(Friendships.socialId(b)) < 0 ? a : b;
        Resident second = first == a ? b : a;
        String key = privateKey(event, Friendships.socialId(first), Friendships.socialId(second));
        long today = TownCalendar.absoluteDay(level);
        String text = first.getName().getString() + "和" + second.getName().getString() + action;
        remember(level, first, second, key, today, text, count, days, interest);
        remember(level, second, first, key, today, text, count, days, interest);
    }

    private static void remember(ServerLevel level, Resident actor, Resident other, String key,
                                 long day, String text, int count, int days) {
        remember(level, actor, other, key, day, text, count, days, null);
    }

    private static void remember(ServerLevel level, Resident actor, Resident other, String key,
                                 long day, String text, int count, int days, PreferenceView interest) {
        var evidence = snapshot(level, actor, other, count, days);
        if (interest != null) {
            evidence = new MemoryState.Evidence(evidence.actor(), evidence.name(), evidence.other(),
                    evidence.otherName(), evidence.town(), evidence.place(), evidence.dimension(),
                    evidence.position(), count, days, interest.id(), interest.category(), interest.name());
        }
        actor.getMemoryState().remember(key, day, text, day, evidence);
    }

    /** 业务成功后由所属领域写个人事实，此处只提供当时的身份与地点，不重复结算。 */
    public static MemoryState.Evidence individualEvidence(ServerLevel level, Resident actor) {
        return snapshot(level, actor, null, 0, 0);
    }

    private static MemoryState.Evidence snapshot(ServerLevel level, Resident actor, Resident other, int count, int days) {
        UUID home = actor.getIdentity().townId();
        Town town = home == null ? null : TownSaveData.get(level).findTown(home);
        // 保存所属镇与真实坐标，不能用镇籍推定这两人当时在镇内的哪个场所。
        return new MemoryState.Evidence(Friendships.socialId(actor), actor.getName().getString(),
                other == null ? null : Friendships.socialId(other), other == null ? "" : other.getName().getString(),
                home, town == null ? "" : town.name(), level.dimension().location().toString(),
                actor.blockPosition().asLong(), count, days);
    }

    // ==========================================================
    //  公告（与 UnlockNotices 同口径：只发给本镇相关玩家，每条一次）
    // ==========================================================

    private static void announce(ServerLevel level, UUID townId, Component text) {
        Town town = TownSaveData.get(level).findTown(townId);
        if (town == null) {
            return;
        }
        Component message = text.copy().withStyle(ChatFormatting.GRAY);
        for (ServerLevel dimension : level.getServer().getAllLevels()) {
            for (ServerPlayer player : dimension.players()) {
                if (town.members().containsKey(player.getUUID())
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
