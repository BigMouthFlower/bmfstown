package com.bmf.bmfstown.notice;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.PlainTextContents;
import net.minecraft.network.chat.contents.TranslatableContents;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 可本地化的结构化文本节点。服务端保存结构和当时捕获的名称，客户端按语言展开；
 * 链接点保存稳定业务 ID，不使用姓名搜索或任意命令。
 */
public final class NoticeNode {
    public static final int MAX_DEPTH = 6;
    public static final int MAX_CHILDREN = 16;
    public static final int MAX_TEXT = 240;
    public static final int MAX_KEY = 160;

    public enum Kind { TEXT, TRANS, LINK, SEQ }

    public enum LinkType {
        RESIDENT("resident"), TOWN("town"), LOCATION("location"), BUILDING("building"),
        ZONE("zone"), ITEM("item"), ORDER("order"), KNOWLEDGE("knowledge"),
        FOREIGN("foreign");

        public final String id;

        LinkType(String id) {
            this.id = id;
        }

        public static LinkType byId(String id) {
            if (id == null) return null;
            for (LinkType t : values()) {
                if (t.id.equals(id)) return t;
            }
            return null;
        }
    }

    private final Kind kind;
    private final String text;
    private final String key;
    private final List<NoticeNode> children;
    private final LinkType linkType;
    private final UUID refA;
    private final UUID refB;
    private final String extra;
    private final String hoverKey;

    private NoticeNode(Kind kind, String text, String key, List<NoticeNode> children,
                       LinkType linkType, UUID refA, UUID refB, String extra, String hoverKey) {
        this.kind = kind;
        this.text = text == null ? "" : text;
        this.key = key == null ? "" : key;
        this.children = children == null ? List.of() : List.copyOf(children);
        this.linkType = linkType;
        this.refA = refA;
        this.refB = refB;
        this.extra = extra == null ? "" : extra;
        this.hoverKey = hoverKey == null ? "" : hoverKey;
    }

    public static NoticeNode empty() {
        return new NoticeNode(Kind.SEQ, "", "", List.of(), null, null, null, "", "");
    }

    public static NoticeNode text(String value) {
        return new NoticeNode(Kind.TEXT, cap(value, MAX_TEXT), "", List.of(), null, null, null, "", "");
    }

    public static NoticeNode trans(String key, NoticeNode... args) {
        return new NoticeNode(Kind.TRANS, "", cap(key, MAX_KEY), List.of(args), null, null, null, "", "");
    }

    public static NoticeNode trans(String key, Object... args) {
        List<NoticeNode> nodes = new ArrayList<>();
        for (Object arg : args) nodes.add(fromArg(arg));
        return new NoticeNode(Kind.TRANS, "", cap(key, MAX_KEY), nodes, null, null, null, "", "");
    }

    public static NoticeNode seq(NoticeNode... parts) {
        return new NoticeNode(Kind.SEQ, "", "", List.of(parts), null, null, null, "", "");
    }

    public static NoticeNode seq(List<NoticeNode> parts) {
        return new NoticeNode(Kind.SEQ, "", "", parts, null, null, null, "", "");
    }

    /** 带链接的节点：label 用捕获的名称或词条 key，点击由服务端重验。 */
    public static NoticeNode link(LinkType type, UUID a, UUID b, String extra,
                                  String label, String labelKey, String hoverKey) {
        return new NoticeNode(Kind.LINK, cap(label, MAX_TEXT), cap(labelKey, MAX_KEY),
                List.of(), type, a, b, cap(extra, 200), cap(hoverKey, MAX_KEY));
    }

    /** 人物链接：extra 存职业显示键（可空），供客户端悬停说明身份职业。 */
    public static NoticeNode resident(UUID id, String name, String professionKey) {
        NoticeNode base = link(LinkType.RESIDENT, id, null, "", name, "", "notice.bmfstown.hover.resident");
        if (professionKey == null || professionKey.isEmpty()) return base;
        return new NoticeNode(Kind.LINK, base.text, "", List.of(), LinkType.RESIDENT, id, null,
                cap(professionKey, MAX_KEY), "notice.bmfstown.hover.resident_profession");
    }

    public static NoticeNode town(UUID id, String name) {
        return link(LinkType.TOWN, id, null, "", name, "", "notice.bmfstown.hover.town");
    }

    public static NoticeNode location(String dimension, int x, int y, int z, String label,
                                      UUID townId, String hoverKey) {
        return link(LinkType.LOCATION, townId, null, dimension + "|" + x + "|" + y + "|" + z,
                label, "", hoverKey == null || hoverKey.isEmpty() ? "notice.bmfstown.hover.location" : hoverKey);
    }

    public static NoticeNode building(UUID buildingId, UUID townId, String name) {
        return link(LinkType.BUILDING, buildingId, townId, "", name, "", "notice.bmfstown.hover.building");
    }

    public static NoticeNode zone(UUID zoneId, UUID townId, String name) {
        return link(LinkType.ZONE, zoneId, townId, "", name, "", "notice.bmfstown.hover.zone");
    }

    /** 物品链接：text 为兜底名称，key 为物品名称翻译键，extra 为物品 ID。 */
    public static NoticeNode item(String itemId, String nameKey, String fallbackName) {
        return new NoticeNode(Kind.LINK, cap(fallbackName == null ? itemId : fallbackName, MAX_TEXT),
                cap(nameKey, MAX_KEY), List.of(), LinkType.ITEM, null, null, cap(itemId, 200),
                "notice.bmfstown.hover.item");
    }

    public static NoticeNode order(UUID townId, UUID orderId, String name) {
        return link(LinkType.ORDER, orderId, townId, "", name, "", "notice.bmfstown.hover.order");
    }

    public static NoticeNode knowledge(String entryId, String name) {
        return link(LinkType.KNOWLEDGE, null, null, entryId, name, "", "notice.bmfstown.hover.knowledge");
    }

    /** 外镇档案链接：refA 为外镇/商团档案 ID，refB 为本镇 ID，extra 为空。 */
    public static NoticeNode foreign(UUID factionId, UUID hostTownId, String name) {
        return link(LinkType.FOREIGN, factionId, hostTownId, "", name, "", "notice.bmfstown.hover.foreign");
    }

    /** 真实地点定位：显示文字走翻译键，坐标只交给服务端重验后的定位流程。 */
    public static NoticeNode locationLink(UUID townId, String dimension, int x, int y, int z, String labelKey) {
        return link(LinkType.LOCATION, townId, null, dimension + "|" + x + "|" + y + "|" + z,
                "", labelKey, "notice.bmfstown.hover.location");
    }

    private static NoticeNode fromArg(Object arg) {
        if (arg == null) return text("");
        if (arg instanceof NoticeNode node) return node;
        if (arg instanceof Component component) return fromComponent(component);
        if (arg instanceof Number number) return text(String.valueOf(number));
        return text(String.valueOf(arg));
    }

    /**
     * 把服务端已有的 Component（例如 WorkReasons 的嵌套句子）转成结构化节点。
     * 只保留文本与翻译键，丢弃原样式；链接由业务方在需要处显式调用 link 构造。
     */
    public static NoticeNode fromComponent(Component component) {
        if (component == null) return empty();
        List<NoticeNode> parts = new ArrayList<>();
        var contents = component.getContents();
        if (contents instanceof PlainTextContents literal) {
            if (!literal.text().isEmpty()) parts.add(text(literal.text()));
        } else if (contents instanceof TranslatableContents trans) {
            List<NoticeNode> args = new ArrayList<>();
            for (Object arg : trans.getArgs()) args.add(fromArg(arg));
            parts.add(new NoticeNode(Kind.TRANS, "", cap(trans.getKey(), MAX_KEY), args,
                    null, null, null, "", ""));
        } else {
            String raw = component.getString();
            if (!raw.isEmpty()) parts.add(text(raw));
        }
        for (Component sibling : component.getSiblings()) {
            parts.add(fromComponent(sibling));
        }
        return parts.size() == 1 ? parts.getFirst() : seq(parts);
    }

    private static String cap(String value, int max) {
        if (value == null) return "";
        return value.length() <= max ? value : value.substring(0, max);
    }

    public Kind kind() { return kind; }
    public String text() { return text; }
    public String key() { return key; }
    public List<NoticeNode> children() { return children; }
    public LinkType linkType() { return linkType; }
    public UUID refA() { return refA; }
    public UUID refB() { return refB; }
    public String extra() { return extra; }
    public String hoverKey() { return hoverKey; }
    public boolean isLink() { return kind == Kind.LINK; }
    public boolean isEmpty() { return kind == Kind.SEQ && children.isEmpty() || kind == Kind.TEXT && text.isEmpty(); }

    // ---------------- NBT ----------------

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putString("K", kind.name());
        if (!text.isEmpty()) tag.putString("T", text);
        if (!key.isEmpty()) tag.putString("Y", key);
        if (!children.isEmpty()) {
            ListTag list = new ListTag();
            for (NoticeNode child : children) list.add(child.save());
            tag.put("C", list);
        }
        if (linkType != null) {
            tag.putString("L", linkType.id);
            if (refA != null) tag.putUUID("A", refA);
            if (refB != null) tag.putUUID("B", refB);
            if (!extra.isEmpty()) tag.putString("E", extra);
            if (!hoverKey.isEmpty()) tag.putString("H", hoverKey);
        }
        return tag;
    }

    public static NoticeNode load(CompoundTag tag) {
        Kind kind;
        try {
            kind = Kind.valueOf(tag.getString("K"));
        } catch (IllegalArgumentException e) {
            return empty();
        }
        List<NoticeNode> children = new ArrayList<>();
        for (Tag raw : tag.getList("C", Tag.TAG_COMPOUND)) {
            if (children.size() >= MAX_CHILDREN) break;
            children.add(load((CompoundTag) raw));
        }
        return new NoticeNode(kind, cap(tag.getString("T"), MAX_TEXT), cap(tag.getString("Y"), MAX_KEY),
                children, LinkType.byId(tag.getString("L")),
                tag.hasUUID("A") ? tag.getUUID("A") : null, tag.hasUUID("B") ? tag.getUUID("B") : null,
                cap(tag.getString("E"), 200), cap(tag.getString("H"), MAX_KEY));
    }

    // ---------------- network ----------------

    public void write(FriendlyByteBuf buf) {
        write(buf, 0);
    }

    private void write(FriendlyByteBuf buf, int depth) {
        if (depth > MAX_DEPTH) throw new IllegalArgumentException("notice node too deep");
        buf.writeByte(kind.ordinal());
        switch (kind) {
            case TEXT -> buf.writeUtf(cap(text, MAX_TEXT), MAX_TEXT);
            case TRANS -> {
                buf.writeUtf(cap(key, MAX_KEY), MAX_KEY);
                int n = Math.min(children.size(), MAX_CHILDREN);
                buf.writeByte(n);
                for (int i = 0; i < n; i++) children.get(i).write(buf, depth + 1);
            }
            case SEQ -> {
                int n = Math.min(children.size(), MAX_CHILDREN);
                buf.writeByte(n);
                for (int i = 0; i < n; i++) children.get(i).write(buf, depth + 1);
            }
            case LINK -> {
                buf.writeByte(linkType == null ? 255 : linkType.ordinal());
                buf.writeUtf(cap(text, MAX_TEXT), MAX_TEXT);
                buf.writeUtf(cap(key, MAX_KEY), MAX_KEY);
                buf.writeBoolean(refA != null);
                if (refA != null) buf.writeUUID(refA);
                buf.writeBoolean(refB != null);
                if (refB != null) buf.writeUUID(refB);
                buf.writeUtf(cap(extra, 200), 200);
                buf.writeUtf(cap(hoverKey, MAX_KEY), MAX_KEY);
            }
        }
    }

    public static NoticeNode read(FriendlyByteBuf buf) {
        return read(buf, 0);
    }

    private static NoticeNode read(FriendlyByteBuf buf, int depth) {
        if (depth > MAX_DEPTH) throw new io.netty.handler.codec.DecoderException("notice node too deep");
        int ordinal = buf.readUnsignedByte();
        Kind[] kinds = Kind.values();
        if (ordinal >= kinds.length) throw new io.netty.handler.codec.DecoderException("invalid notice node kind");
        Kind kind = kinds[ordinal];
        switch (kind) {
            case TEXT -> {
                return text(buf.readUtf(MAX_TEXT));
            }
            case TRANS -> {
                String key = buf.readUtf(MAX_KEY);
                int n = buf.readUnsignedByte();
                if (n > MAX_CHILDREN) throw new io.netty.handler.codec.DecoderException("too many notice args");
                List<NoticeNode> args = new ArrayList<>(n);
                for (int i = 0; i < n; i++) args.add(read(buf, depth + 1));
                return new NoticeNode(Kind.TRANS, "", key, args, null, null, null, "", "");
            }
            case SEQ -> {
                int n = buf.readUnsignedByte();
                if (n > MAX_CHILDREN) throw new io.netty.handler.codec.DecoderException("too many notice parts");
                List<NoticeNode> parts = new ArrayList<>(n);
                for (int i = 0; i < n; i++) parts.add(read(buf, depth + 1));
                return new NoticeNode(Kind.SEQ, "", "", parts, null, null, null, "", "");
            }
            case LINK -> {
                int t = buf.readUnsignedByte();
                LinkType[] types = LinkType.values();
                if (t >= types.length) throw new io.netty.handler.codec.DecoderException("invalid link type");
                String text = buf.readUtf(MAX_TEXT);
                String key = buf.readUtf(MAX_KEY);
                UUID a = buf.readBoolean() ? buf.readUUID() : null;
                UUID b = buf.readBoolean() ? buf.readUUID() : null;
                String extra = buf.readUtf(200);
                String hover = buf.readUtf(MAX_KEY);
                return new NoticeNode(Kind.LINK, text, key, List.of(), types[t], a, b, extra, hover);
            }
            default -> throw new io.netty.handler.codec.DecoderException("invalid notice node");
        }
    }
}
