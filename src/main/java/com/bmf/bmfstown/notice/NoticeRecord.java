package com.bmf.bmfstown.notice;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;

import javax.annotation.Nullable;
import java.util.UUID;

/** 一位玩家持有的一条通知。每条记录只代表一次已发生的事件，不随后续状态变化改写。 */
public final class NoticeRecord {
    public static final byte FLAG_READ = 1;
    /** 旧档“已解决”位，仅用于兼容读取，不再写入或展示。 */
    private static final byte LEGACY_RESOLVED = 2;
    public static final byte FLAG_STALE = 4;
    public static final byte FLAG_SERVER = 8;

    /** 事件序号，也是稳定记录 ID。 */
    public long id;
    public long dayTime;
    public int clockMinutes;
    public NoticeCategory category;
    public NoticeNode text;
    public NoticeNode extra;
    public NoticeNode date;
    public byte flags;
    /** 非空表示城镇范围记录，同步时按当前镇成员或实际在镇重新校验。 */
    @Nullable public UUID scopeTown;

    public NoticeRecord(long id, NoticeCategory category, NoticeNode text, @Nullable NoticeNode extra) {
        this.id = id;
        this.category = category;
        this.text = text == null ? NoticeNode.empty() : text;
        this.extra = extra == null ? NoticeNode.empty() : extra;
        this.date = NoticeNode.empty();
    }

    public boolean read() { return (flags & FLAG_READ) != 0; }
    public boolean stale() { return (flags & FLAG_STALE) != 0; }
    public boolean serverScope() { return (flags & FLAG_SERVER) != 0; }

    public void setRead(boolean value) { flags = (byte) (value ? flags | FLAG_READ : flags & ~FLAG_READ); }
    public void setStale(boolean value) { flags = (byte) (value ? flags | FLAG_STALE : flags & ~FLAG_STALE); }
    public void setServerScope(boolean value) { flags = (byte) (value ? flags | FLAG_SERVER : flags & ~FLAG_SERVER); }

    public void stamp(long dayTime) {
        this.dayTime = dayTime;
        long clock = Math.floorMod(dayTime + 6000L, 24000L);
        this.clockMinutes = (int) (clock * 60L / 1000L);
    }

    public void setDate(NoticeNode date) {
        this.date = date == null ? NoticeNode.empty() : date;
    }

    public NoticeRecord copy() {
        NoticeRecord r = new NoticeRecord(id, category, text, extra);
        r.dayTime = dayTime;
        r.clockMinutes = clockMinutes;
        r.date = date;
        r.flags = flags;
        r.scopeTown = scopeTown;
        return r;
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putLong("Id", id);
        tag.putLong("DayTime", dayTime);
        tag.putInt("Clock", clockMinutes);
        tag.putString("Category", category.name());
        tag.put("Text", text.save());
        if (!extra.isEmpty()) tag.put("Extra", extra.save());
        if (!date.isEmpty()) tag.put("Date", date.save());
        tag.putByte("Flags", flags);
        if (scopeTown != null) tag.putUUID("ScopeTown", scopeTown);
        return tag;
    }

    public static NoticeRecord load(CompoundTag tag) {
        NoticeCategory category = NoticeCategory.byName(tag.getString("Category"));
        if (category == null) category = NoticeCategory.CALENDAR;
        NoticeNode text = tag.contains("Text", Tag.TAG_COMPOUND) ? NoticeNode.load(tag.getCompound("Text"))
                : NoticeNode.empty();
        NoticeNode extra = tag.contains("Extra", Tag.TAG_COMPOUND) ? NoticeNode.load(tag.getCompound("Extra"))
                : NoticeNode.empty();
        NoticeRecord r = new NoticeRecord(tag.getLong("Id"), category, text, extra);
        r.dayTime = tag.getLong("DayTime");
        r.clockMinutes = tag.getInt("Clock");
        if (tag.contains("Date", Tag.TAG_COMPOUND)) r.date = NoticeNode.load(tag.getCompound("Date"));
        // 旧档可能带已解决位与 Problem 字段：只读入仍然有效的标记，不保留旧生命周期字段。
        r.flags = (byte) (tag.getByte("Flags") & ~LEGACY_RESOLVED);
        if (tag.hasUUID("ScopeTown")) r.scopeTown = tag.getUUID("ScopeTown");
        return r;
    }

    public void write(FriendlyByteBuf buf) {
        buf.writeVarLong(id);
        buf.writeVarLong(dayTime);
        buf.writeVarInt(clockMinutes);
        buf.writeEnum(category);
        text.write(buf);
        buf.writeBoolean(!extra.isEmpty());
        if (!extra.isEmpty()) extra.write(buf);
        buf.writeBoolean(!date.isEmpty());
        if (!date.isEmpty()) date.write(buf);
        buf.writeByte((byte) (flags & ~LEGACY_RESOLVED));
        buf.writeBoolean(scopeTown != null);
        if (scopeTown != null) buf.writeUUID(scopeTown);
    }

    public static NoticeRecord read(FriendlyByteBuf buf) {
        long id = buf.readVarLong();
        long dayTime = buf.readVarLong();
        int clock = buf.readVarInt();
        NoticeCategory category = buf.readEnum(NoticeCategory.class);
        NoticeNode text = NoticeNode.read(buf);
        NoticeNode extra = buf.readBoolean() ? NoticeNode.read(buf) : NoticeNode.empty();
        NoticeNode date = buf.readBoolean() ? NoticeNode.read(buf) : NoticeNode.empty();
        NoticeRecord r = new NoticeRecord(id, category, text, extra);
        r.dayTime = dayTime;
        r.clockMinutes = clock;
        r.date = date;
        r.flags = buf.readByte();
        r.scopeTown = buf.readBoolean() ? buf.readUUID() : null;
        return r;
    }
}
