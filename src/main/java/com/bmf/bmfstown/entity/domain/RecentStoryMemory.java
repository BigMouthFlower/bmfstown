package com.bmf.bmfstown.entity.domain;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * 容量受限的近期谈资：各主题一件亲历，另有一张直接听闻的回执。
 * 使用原实体附加 NBT，不复制到人物履历或永久铭记，也不从旧档猜测经历。
 */
public final class RecentStoryMemory {
    private static final String KEY = "bmfstown:life_topics_v1";
    private static final String HEARD = "HeardFrom";
    private static final int DAYS = 5;
    private static final long TICKS = 24000L * DAYS;

    private final Supplier<CompoundTag> persistent;

    RecentStoryMemory(Supplier<CompoundTag> persistent) {
        this.persistent = persistent;
    }

    public record Context(UUID owner, UUID town, String dimension, long day, long tick) {}

    public record Fact(UUID id, String detail, long day, long tick, boolean told, UUID listener,
                       boolean heard, boolean followedUp) {}

    public record Receipt(UUID id, String subject, String detail, UUID source, long day) {}

    private CompoundTag state() {
        return persistent.get().getCompound(KEY);
    }

    public Fact latest(Context at, String subject) {
        var row = state().getCompound(subject);
        if (!valid(at, row, subject)) return null;
        return new Fact(row.getUUID("Id"), row.getString("Detail"), row.getLong("Day"), row.getLong("Tick"),
                row.getBoolean("Told"), row.hasUUID("To") ? row.getUUID("To") : null,
                row.getBoolean("Asked"), row.getBoolean("Replied"));
    }

    public Receipt heard(Context at) {
        var row = state().getCompound(HEARD);
        var subject = row.getString("Subject");
        return !subject.isEmpty() && row.hasUUID("Source") && valid(at, row, subject)
                ? new Receipt(row.getUUID("Id"), subject, row.getString("Detail"), row.getUUID("Source"),
                        row.getLong("Day"))
                : null;
    }

    /** 只能在真实的亲历入口调用。以新事实替换同类最近一件，不备份历史。 */
    public void remember(Context at, String subject, String detail) {
        var data = state();
        data.put(subject, stamp(at, subject, UUID.randomUUID(), detail));
        persistent.get().put(KEY, data);
    }

    /** 开场确实说出才扣除该条事实的讲述机会。更换听者也不会使其恢复。 */
    public boolean markTold(Context at, String subject, UUID id, UUID listener) {
        var fact = latest(at, subject);
        if (fact == null || !fact.id().equals(id) || fact.told() || at.owner().equals(listener)) return false;
        var row = state().getCompound(subject);
        row.putBoolean("Told", true);
        row.putUUID("To", listener);
        state().putString("LastSubject", subject);
        return true;
    }

    public String lastSubject() {
        return state().getString("LastSubject");
    }

    /** 已真实完成回应；仅给当面听见的人保留最新一张回执，不生成另一份亲历。 */
    public boolean recordHearing(Context at, String subject, UUID id, Context listener, RecentStoryMemory recipient) {
        var fact = latest(at, subject);
        if (fact == null || !fact.id().equals(id) || !fact.told() || fact.heard()
                || !listener.owner().equals(fact.listener()) || !sameEncounter(at, listener)) return false;
        var receipt = stamp(listener, subject, id, fact.detail());
        receipt.putUUID("Source", at.owner());
        var data = recipient.state();
        data.put(HEARD, receipt);
        recipient.persistent.get().put(KEY, data);
        state().getCompound(subject).putBoolean("Asked", true);
        return true;
    }

    /** 原有限定的隔日回访。消耗对应回执，永久不刷新原事实日期。 */
    public boolean finishFollowup(Context at, String subject, UUID id, Context original, RecentStoryMemory source) {
        var receipt = heard(at);
        var fact = source.latest(original, subject);
        if (receipt == null || fact == null || !id.equals(receipt.id()) || !id.equals(fact.id())
                || !subject.equals(receipt.subject()) || !fact.detail().equals(receipt.detail())
                || !original.owner().equals(receipt.source()) || !at.owner().equals(fact.listener())
                || !fact.told() || !fact.heard() || fact.followedUp()
                || receipt.day() >= at.day() || !sameEncounter(at, original)) return false;
        source.state().getCompound(subject).putBoolean("Replied", true);
        state().remove(HEARD);
        return true;
    }

    /** 日结只移除明确到期的暂存行。未来时戳或其他数据保持原状。 */
    void prune(long day, long tick) {
        var data = state();
        for (var key : List.copyOf(data.getAllKeys())) {
            var row = data.getCompound(key);
            if (row.hasUUID("Id") && (key.equals(HEARD) || key.equals(row.getString("Subject")))
                    && expired(row, day, tick)) data.remove(key);
        }
    }

    private static CompoundTag stamp(Context at, String subject, UUID id, String detail) {
        var row = new CompoundTag();
        row.putUUID("Owner", at.owner());
        row.putUUID("Town", at.town());
        row.putString("Dimension", at.dimension());
        row.putUUID("Id", id);
        row.putLong("Day", at.day());
        row.putLong("Tick", at.tick());
        row.putString("Subject", subject);
        row.putString("Detail", detail);
        return row;
    }

    private static boolean sameEncounter(Context a, Context b) {
        return !a.owner().equals(b.owner()) && Objects.equals(a.town(), b.town())
                && a.dimension().equals(b.dimension()) && a.day() == b.day() && a.tick() == b.tick();
    }

    private static boolean valid(Context at, CompoundTag row, String subject) {
        return row.hasUUID("Id") && row.hasUUID("Owner") && row.hasUUID("Town")
                && row.getUUID("Owner").equals(at.owner()) && row.getUUID("Town").equals(at.town())
                && at.dimension().equals(row.getString("Dimension"))
                && row.contains("Detail", Tag.TAG_STRING) && subject.equals(row.getString("Subject"))
                && hasTime(row) && row.getLong("Day") <= at.day() && row.getLong("Tick") <= at.tick()
                && !expired(row, at.day(), at.tick());
    }

    private static boolean hasTime(CompoundTag row) {
        return row.contains("Day", Tag.TAG_LONG) && row.contains("Tick", Tag.TAG_LONG);
    }

    private static boolean expired(CompoundTag row, long day, long tick) {
        return hasTime(row) && (row.getLong("Day") <= day - DAYS || row.getLong("Tick") <= tick - TICKS);
    }
}
