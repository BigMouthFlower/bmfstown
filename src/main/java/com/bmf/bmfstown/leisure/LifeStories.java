package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.chronicle.Friendships;
import com.bmf.bmfstown.entity.Resident;
import net.minecraft.core.registries.BuiltInRegistries;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.event.Occurrence;
import net.minecraft.world.item.ItemStack;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;

import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * 本人只记每类最新的一件小事。听者只有一张回执，只有再遇原讲述人才能追问。
 * 不备份书名、坐标、经历日期或第三人。既不参与同好判定，也不是个人履历。
 */
public final class LifeStories {
    private LifeStories() {}

    private static final String KEY = "bmfstown:life_topics_v1";
    private static final String HEARD = "HeardFrom";
    private static final int DAYS = 5;

    // 服务端短时选题限流，按世界、城镇隔离，不当作镇民知情或记忆；重开世界清空。
    private static final java.util.Map<ServerLevel, java.util.LinkedHashMap<UUID, Meals>> MEALS =
            new java.util.WeakHashMap<>();
    private record Meals(long day, long tick, java.util.Set<String> dishes) {}

    private static boolean mealAvailable(ServerLevel level, UUID town, String dish) {
        var towns = MEALS.get(level);
        var recent = towns == null ? null : towns.get(town);
        return recent == null || (level.getGameTime() - recent.tick() >= 1200
                && (TownCalendar.absoluteDay(level) != recent.day() || !recent.dishes().contains(dish)));
    }

    private static void markMeal(ServerLevel level, UUID town, String dish) {
        var towns = MEALS.computeIfAbsent(level, ignored -> new java.util.LinkedHashMap<>());
        var old = towns.remove(town);
        if (towns.size() >= 256) towns.pollFirstEntry();
        long day = TownCalendar.absoluteDay(level);
        var dishes = old != null && old.day() == day ? old.dishes() : new java.util.HashSet<String>();
        dishes.add(dish);
        towns.put(town, new Meals(day, level.getGameTime(), dishes));
    }

    enum Kind { BOOK, STUDY, BUILD, DRINK, FIRE, WATCH, MEAL, WORK, SPAR }

    /** 用餐已真正结束；只谈食物的种类，不声称喜欢、饱腹或得到奖励。 */
    @Occurrence(value = "life.meal", resumes = "nutrition.fed", topic = "life.experience")
    public static void ate(ServerLevel level, Resident resident, ItemStack food) {
        if (!food.isEmpty()) witnessed(level, resident, Kind.MEAL,
                BuiltInRegistries.ITEM.getKey(food.getItem()).toString());
    }

    /** 有真实操作，不要求有成品；只谈当时从事的工种，不宣称当前职业或订单结果。 */
    @Occurrence(value = "life.work", topic = "life.experience")
    static void worked(ServerLevel level, Resident resident) {
        ProfessionType job = resident.getIdentity().profession();
        if (!job.isReal()) return;
        var last = state(resident).getCompound(Kind.WORK.name());
        if (valid(level, resident, last, Kind.WORK) && last.getLong("Day") == TownCalendar.absoluteDay(level)
                && job.getSerializedName().equals(last.getString("Detail"))) return;
        witnessed(level, resident, Kind.WORK, job.getSerializedName());
    }

    public static void observedBuilding(ServerLevel level, Resident observer, ResourceLocation block) {
        if (block != null && BuiltInRegistries.BLOCK.containsKey(block)) {
            witnessed(level, observer, Kind.BUILD, block.toString());
        }
    }

    static void witnessed(ServerLevel level, Resident owner, Kind kind) {
        if (kind != Kind.BUILD && kind != Kind.MEAL && kind != Kind.WORK) witnessed(level, owner, kind, "");
    }

    private static void witnessed(ServerLevel level, Resident owner, Kind kind, String detail) {
        if (!local(level, owner)) return;
        CompoundTag data = state(owner);
        CompoundTag fact = stamp(level, owner, kind, UUID.randomUUID(), detail);
        data.put(kind.name(), fact);
        owner.getPersistentData().put(KEY, data);
    }

    private static CompoundTag stamp(ServerLevel level, Resident owner, Kind kind, UUID token, String detail) {
        CompoundTag row = new CompoundTag();
        row.putUUID("Owner", owner.getUUID());
        row.putUUID("Town", owner.getIdentity().townId());
        row.putString("Dimension", level.dimension().location().toString());
        row.putUUID("Id", token);
        row.putLong("Day", TownCalendar.absoluteDay(level));
        row.putLong("Tick", level.getGameTime());
        row.putString("Subject", kind.name());
        row.putString("Detail", detail);
        return row;
    }

    private static CompoundTag state(Resident resident) {
        return resident.getPersistentData().getCompound(KEY);
    }

    private static boolean local(ServerLevel level, Resident r) {
        return r.level() == level && r.isAlive() && !r.isRemoved()
                && !r.getIdentity().isForeignVisitor() && r.getIdentity().townId() != null;
    }

    private static boolean valid(ServerLevel level, Resident r, CompoundTag row, Kind kind) {
        if (!local(level, r) || !row.hasUUID("Id") || !row.hasUUID("Owner") || !row.hasUUID("Town")
                || !row.getUUID("Owner").equals(r.getUUID())
                || !row.getUUID("Town").equals(r.getIdentity().townId())
                || !level.dimension().location().toString().equals(row.getString("Dimension"))
                || !row.contains("Day", Tag.TAG_LONG) || !row.contains("Tick", Tag.TAG_LONG)
                || !row.contains("Detail", Tag.TAG_STRING) || !kind.name().equals(row.getString("Subject"))) return false;
        long now = level.getGameTime(), day = TownCalendar.absoluteDay(level);
        return row.getLong("Day") <= day && row.getLong("Day") > day - DAYS
                && row.getLong("Tick") <= now && row.getLong("Tick") > now - 24000L * DAYS;
    }

    static boolean ready(ServerLevel level, Resident speaker, Resident listener) {
        return local(level, speaker) && local(level, listener) && Friendships.compatible(speaker, listener)
                && free(speaker) && free(listener) && EncounterGeometry.mutualSight(speaker, listener);
    }

    private static boolean free(Resident r) {
        return !r.isSleeping() && !r.isUsingItem() && !r.isUnderThreat() && !r.isOnFire()
                && r.hurtTime == 0 && !r.getLeisureGoal().isSparring() && !r.isForaging();
    }

    private static UUID seat(Resident r) {
        return r.getVehicle() == null ? null : r.getVehicle().getUUID();
    }

    /** 一个普通开场只能说自己的事；回访只能对原讲述者说，不能再传给第三个人。 */
    static Exchange choose(ServerLevel level, Resident speaker, Resident listener, Friendships.Venue venue) {
        return choose(level, speaker, listener, venue, null);
    }

    static Exchange choose(ServerLevel level, Resident speaker, Resident listener, Friendships.Venue venue,
                           Kind justTold) {
        if (!ready(level, speaker, listener)) return null;
        var data = state(speaker);
        long day = TownCalendar.absoluteDay(level);
        if (data.contains("Spoke", Tag.TAG_LONG) && data.getLong("Spoke") >= day) return null;
        CompoundTag heard = data.getCompound(HEARD);
        if (heard.hasUUID("Source") && listener.getUUID().equals(heard.getUUID("Source"))
                && day > heard.getLong("Day")) {
            for (Kind kind : Kind.values()) {
                if (!valid(level, speaker, heard, kind)) continue;
                var question = from(heard, speaker, listener, kind, true);
                if (question.proven(level, speaker, listener)) return question;
            }
        }

        var last = state(listener).getCompound(HEARD);
        if (last.contains("Day", Tag.TAG_LONG) && last.getLong("Day") >= day) return null;
        Exchange latest = null;
        long best = Long.MIN_VALUE;
        // 优先有辨识度的经历；日常吃饭、反复进酒馆不凭最新时间长期独占。
        String previous = data.getString("LastSubject");
        for (Kind kind : Kind.values()) {
            if (kind == justTold) continue;
            if (kind == Kind.FIRE && venue == Friendships.Venue.CAMPFIRE) continue;
            var fact = data.getCompound(kind.name());
            if (!valid(level, speaker, fact, kind) || fact.getBoolean("Told")) continue;
            if (kind == Kind.MEAL && !mealAvailable(level, speaker.getIdentity().townId(), fact.getString("Detail"))) continue;
            long priority = switch (kind) {
                case BUILD, STUDY, WATCH, SPAR -> 2L;
                case BOOK, WORK, FIRE -> 1L;
                case DRINK, MEAL -> 0L;
            };
            if (kind.name().equals(previous)) priority -= 4;
            long score = priority * 24000L + (fact.getLong("Tick") - level.getGameTime());
            if (score <= best) continue;
            var exchange = from(fact, speaker, listener, kind, false);
            if (exchange.line(false) == null) continue;
            latest = exchange;
            best = score;
        }
        return latest;
    }

    private static Exchange from(CompoundTag row, Resident speaker, Resident listener, Kind kind, boolean revisit) {
        return new Exchange(kind, row.getUUID("Id"), row.getString("Detail"), revisit,
                speaker.getUUID(), listener.getUUID(), seat(speaker), seat(listener));
    }

    record Exchange(Kind kind, UUID token, String detail, boolean revisit,
                    UUID speakerId, UUID listenerId, UUID speakerSeat, UUID listenerSeat) {
        Component line(boolean reply) {
            String mode = revisit ? (reply ? "answer" : "return") : (reply ? "ask" : "share");
            String key = "dialog.bmfstown.life." + kind.name().toLowerCase(Locale.ROOT) + "." + mode;
            // 同一段问答共用一个变体；不借台词推断性格、评价、行为结果。
            if ((token.hashCode() & 1) != 0) key += ".alt";
            if (kind == Kind.WORK) {
                ProfessionType job = ProfessionType.byName(detail);
                return job.isReal() && job.getSerializedName().equals(detail)
                        ? Component.translatable(key, Component.translatable(job.displayName())) : null;
            }
            if (kind == Kind.MEAL) {
                ResourceLocation food = ResourceLocation.tryParse(detail);
                return food == null || !BuiltInRegistries.ITEM.containsKey(food)
                        || BuiltInRegistries.ITEM.get(food) == net.minecraft.world.item.Items.AIR
                        ? null : Component.translatable(key, BuiltInRegistries.ITEM.get(food).getDescription());
            }
            if (kind != Kind.BUILD) return detail.isEmpty() ? Component.translatable(key) : null;
            ResourceLocation id = ResourceLocation.tryParse(detail);
            if (id == null || !BuiltInRegistries.BLOCK.containsKey(id)) return null;
            return Component.translatable(key, BuiltInRegistries.BLOCK.get(id).getName());
        }

        private boolean matches(ServerLevel level, Resident owner, CompoundTag row) {
            return valid(level, owner, row, kind) && token.equals(row.getUUID("Id"))
                    && row.getString("Detail").equals(detail);
        }

        private boolean proven(ServerLevel level, Resident speaker, Resident listener) {
            Resident original = revisit ? listener : speaker;
            var fact = state(original).getCompound(kind.name());
            if (!matches(level, original, fact) || !fact.getBoolean("Told")
                    || !fact.hasUUID("To") || !fact.getUUID("To").equals(revisit ? speakerId : listenerId)) return false;
            if (!revisit) return true;
            var heard = state(speaker).getCompound(HEARD);
            return fact.getBoolean("Asked") && !fact.getBoolean("Replied") && matches(level, speaker, heard) && heard.hasUUID("Source") && listenerId.equals(heard.getUUID("Source"))
                    && heard.getLong("Day") < TownCalendar.absoluteDay(level);
        }

        /** 只在第一句确实发出后扣除这一讲述机会。即使无人回答也不能反复开头。 */
        void opened(ServerLevel level, Resident speaker) {
            var data = state(speaker);
            data.putLong("Spoke", TownCalendar.absoluteDay(level));
            if (!revisit) {
                var fact = data.getCompound(kind.name());
                if (kind == Kind.MEAL) markMeal(level, speaker.getIdentity().townId(), detail);
                data.putString("LastSubject", kind.name());
                fact.putBoolean("Told", true);
                fact.putUUID("To", listenerId);
            }
        }

        boolean stillValid(ServerLevel level, Resident speaker, Resident listener) {
            var last = state(listener).getCompound(HEARD);
            if (!revisit && last.contains("Day", Tag.TAG_LONG) && last.getLong("Day") >= TownCalendar.absoluteDay(level)) return false;
            return speakerId.equals(speaker.getUUID()) && listenerId.equals(listener.getUUID())
                    && Objects.equals(speakerSeat, seat(speaker)) && Objects.equals(listenerSeat, seat(listener))
                    && ready(level, speaker, listener) && proven(level, speaker, listener)
                    && !state(revisit ? listener : speaker).getCompound(kind.name()).getBoolean(revisit ? "Replied" : "Asked");
        }

        /** 仅第二句真正发出后调用。原经历不会因听说、追问和再遇而续期。 */
        boolean answered(ServerLevel level, Resident speaker, Resident listener) {
            if (!stillValid(level, speaker, listener)) return false;
            if (revisit) {
                state(listener).getCompound(kind.name()).putBoolean("Replied", true);
                state(speaker).remove(HEARD);
            } else {
                state(speaker).getCompound(kind.name()).putBoolean("Asked", true);
                var receipt = stamp(level, listener, kind, token, detail);
                receipt.putUUID("Source", speakerId);
                var data = state(listener);
                data.put(HEARD, receipt);
                listener.getPersistentData().put(KEY, data);
            }
            return true;
        }
    }
}
