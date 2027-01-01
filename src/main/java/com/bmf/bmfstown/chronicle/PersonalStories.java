package com.bmf.bmfstown.chronicle;

import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.entity.domain.MemoryState.Experience;

import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

/** 只在查看履历或墓志铭时，从已确认的本人经历按主题排成短文。不读镇志猜测关系。 */
public final class PersonalStories {
    private PersonalStories() {}

    public enum Topic { LIFE, PEOPLE, CAREER, TOWN }

    /** 页只含展示所需的文字，不让客户端持有整份履历或任意反查别人的接口。 */
    public record Page(int page, int pages, int person, int people, String name, String relation,
                       List<Paragraph> paragraphs) {
        public Page { paragraphs = List.copyOf(paragraphs); }
    }

    public static final int PAGE_SIZE = 4;
    private static final int CHUNK = 1600;

    /** 旧档只从有明确定义的稳定键恢复参与者，不从中文正文或当前姓名猜人。 */
    public static UUID counterpart(Experience fact, UUID subject) {
        if (fact.evidence() != null) {
            return subject.equals(fact.evidence().actor()) ? fact.evidence().other() : null;
        }
        String[] fields = fact.key().split(":");
        try {
            if (fact.friendLoss() && (fields.length == 2 || fields.length == 3)) {
                if (fields.length == 3) stableId(fields[2]);
                return stableId(fields[1]);
            }
            if (fields.length == 4 && fields[0].equals("social")
                    && (fields[1].equals("first") || fields[1].equals("friend") || fields[1].equals("close"))) {
                UUID a = stableId(fields[2]), b = stableId(fields[3]);
                return a.equals(subject) ? b : b.equals(subject) ? a : null;
            }
        } catch (IllegalArgumentException ignored) {
            // 旧键格式不认识仍然保留生平正文。
        }
        return null;
    }

    // UUID.fromString 也接受缩写；旧键必须完整匹配，不能把简写当作确证身份。
    private static UUID stableId(String raw) {
        UUID id = UUID.fromString(raw);
        if (!id.toString().equalsIgnoreCase(raw)) throw new IllegalArgumentException("Not a stable ID");
        return id;
    }

    /** 概述的时点只是内部取证截止日，不是故事发生日，永不发给读者。 */
    public record Paragraph(Component body, long epoch, long day, Long deathDay, boolean continued, boolean overview) {
        public Paragraph(String text, long epoch, long day, Long deathDay, boolean continued) {
            this(Component.literal(text), epoch, day, deathDay, continued, false);
        }

        public String text() { return body.getString(); }

        /** 无图形验收和辅助阅读也与实际界面一样，先列独立日期，再排正文。 */
        public Component formatted() {
            if (continued || overview) return body;
            Component date = TownCalendar.formatDate(TownCalendar.dateOf(epoch, day));
            if (deathDay == null) return date.copy().append("\n").append(body);
            var died = TownCalendar.formatDate(TownCalendar.dateOf(epoch, deathDay));
            return Component.translatable("gui.bmfstown.resident.stats.informed", date)
                    .append("\n").append(Component.translatable("gui.bmfstown.resident.stats.died", died))
                    .append("\n").append(body);
        }
    }

    /** 个人经历和生平都只列有确切日期的事实。习惯达标日不能当作发生日。 */
    public static boolean dated(Experience fact) {
        return !fact.key().startsWith("social:habit:");
    }

    private static boolean namedPair(UUID subject, Experience fact) {
        var e = fact.evidence();
        return e != null && subject.equals(e.actor()) && e.other() != null && !subject.equals(e.other())
                && !e.name().isBlank() && !e.otherName().isBlank();
    }

    /** 只替换能由身份和事实键证实的角色；未知键或无法确认的文本不做搜索替换。 */
    public static Component eventText(UUID subject, Experience fact, HistoryNames names) {
        if (!dated(fact)) throw new IllegalArgumentException("A habit has no event date");
        var e = fact.evidence();
        if (e != null && subject.equals(e.actor()) && "pet".equals(e.topicCategory()) && e.topicName() != null) {
            if (fact.key().equals("pet:adopted:" + e.topicId()))
                return Component.translatableWithFallback("story.bmfstown.pet_adopted", "收养了%s。", e.topicName());
            if (fact.key().equals("pet:lost:" + e.topicId()))
                return Component.translatableWithFallback("story.bmfstown.pet_lost", "得知自己的%s离世了。", e.topicName());
        }
        if (fact.key().startsWith("join:")) {
            try {
                UUID town = stableId(fact.key().substring("join:".length()));
                if (e != null && (!subject.equals(e.actor()) || !town.equals(e.town()))) return Component.literal(fact.text());
                String place = names.town(town, "");
                if (!place.isBlank()) return Component.literal("加入了「" + place + "」。");
            } catch (IllegalArgumentException ignored) {
                // 早期非 UUID 键只读原句。
            }
        }
        UUID peer = counterpart(fact, subject);
        if (peer != null && !peer.equals(subject)) {
            String a = names.person(subject, e == null ? "" : e.name());
            String b = names.person(peer, e == null ? "" : e.otherName());
            if (a.isBlank() || b.isBlank()) return Component.literal(fact.text());
            if (fact.key().startsWith("social:first:"))
                return Component.translatableWithFallback("story.bmfstown.met", "%s和%s初次相识。", a, b);
            if (fact.key().startsWith("social:friend:"))
                return Component.translatableWithFallback("story.bmfstown.friends", "%s和%s成了朋友。", a, b);
            if (fact.key().startsWith("social:close:"))
                return Component.translatableWithFallback("story.bmfstown.close", "%s和%s成了亲密朋友。", a, b);
            if (fact.friendLoss())
                return Component.translatableWithFallback("story.bmfstown.loss", "%s得知%s去世了。", a, b);
        }
        return Component.literal(fact.text());
    }

    /** 只由已落档的双人快照解释习惯。没有证据就不生成段落，尤其不能退回旧的统计句。 */
    private static Component habit(UUID subject, Experience fact, HistoryNames names) {
        var e = fact.evidence();
        if (!namedPair(subject, fact) || e.days() < 3 || e.count() < e.days()) return null;
        String a = names.person(subject, e.name()), b = names.person(e.other(), e.otherName());
        String key = fact.key();
        if (key.startsWith("social:habit:sparring:"))
            return Component.translatableWithFallback("story.bmfstown.spar", "%s和%s切磋过好几回。", a, b);
        if (key.startsWith("social:habit:shared_meal:"))
            return Component.translatableWithFallback("story.bmfstown.shared_meal", "%s和%s曾多次同桌用餐。", a, b);
        if (key.startsWith("social:habit:teaching:"))
            return Component.translatableWithFallback("story.bmfstown.lesson", "%s和%s一起上过几回课，一人教，一人学。", a, b);
        if (key.startsWith("social:habit:plaza:"))
            return Component.translatableWithFallback("story.bmfstown.plaza", "%s和%s在广场上聊过好几回。", a, b);
        if (key.startsWith("social:habit:campfire:"))
            return Component.translatableWithFallback("story.bmfstown.campfire", "%s和%s坐在营火旁聊过好几回。", a, b);
        if (key.startsWith("social:habit:tavern:"))
            return Component.translatableWithFallback("story.bmfstown.tavern", "%s和%s在酒馆里聊过好几回。", a, b);
        if (key.startsWith("social:habit:like:") && e.topicName() != null && !e.topicId().isBlank())
            return Component.translatableWithFallback("story.bmfstown.liked",
                    "%s和%s聊天时，都说过自己喜欢%s。", a, b, e.topicName());
        return null;
    }

    /**
     * 人际按第一次出现在履历中的顺序组织；同名的人不合并。碑文只使用该次死亡为止的快照。
     * 仅对当前对象整理概述，正文按需取一页；不对历年经历逐一构造日期或本地化长文本。
     */
    public static Page page(UUID subject, List<Experience> facts, long epoch, Topic topic,
                            int person, int page, Friendships current, HistoryNames names) {
        var peers = new LinkedHashMap<UUID, String>();
        if (topic == Topic.PEOPLE) {
            for (var fact : facts) {
                UUID peer = counterpart(fact, subject);
                if (peer == null || peer.equals(subject) || !dated(fact) && habit(subject, fact, names) == null) continue;
                String name = namedPair(subject, fact) ? fact.evidence().otherName() : "";
                if (!name.isEmpty()) peers.put(peer, name);
                else peers.putIfAbsent(peer, "");
            }
        }
        int who = Math.clamp(person, 0, Math.max(0, peers.size() - 1));
        UUID peer = peers.isEmpty() ? null : new ArrayList<>(peers.keySet()).get(who);
        String name = peer == null ? "" : names.person(peer, peers.get(peer));
        String relation = "";
        List<Paragraph> overview = new ArrayList<>();
        List<Experience> selected = new ArrayList<>();
        for (var fact : facts) {
            String key = fact.key();
            boolean include = switch (topic) {
                case LIFE -> dated(fact);
                case CAREER -> key.startsWith("learned-book:") || key.startsWith("skill-max:");
                case TOWN -> key.startsWith("join:");
                case PEOPLE -> peer != null && peer.equals(counterpart(fact, subject));
            };
            if (!include) continue;
            if (!dated(fact)) {
                Component summary = habit(subject, fact, names);
                if (summary != null) overview.add(new Paragraph(summary, 0, 0, null, false, true));
                continue;
            }
            selected.add(fact);
            if (topic == Topic.PEOPLE) {
                if (key.startsWith("social:close:")) relation = Friendships.Stage.CLOSE.name();
                else if (key.startsWith("social:friend:") && !relation.equals(Friendships.Stage.CLOSE.name()))
                    relation = Friendships.Stage.FRIEND.name();
                else if (key.startsWith("social:first:") && relation.isEmpty())
                    relation = Friendships.Stage.ACQUAINTANCE.name();
            }
        }
        if (peer != null && current != null) {
            var bond = current.bond(subject, peer);
            if (bond != null) relation = bond.stage().name();
        }
        selected.sort(Comparator.comparingLong(Experience::day));
        int total = overview.size();
        for (Experience fact : selected) total += segments(subject, fact, names, epoch, null, 0);
        int pages = Math.max(1, Math.ceilDiv(total, PAGE_SIZE));
        int at = Math.clamp(page, 0, pages - 1);
        int skip = at * PAGE_SIZE;
        List<Paragraph> parts = new ArrayList<>(PAGE_SIZE);
        if (skip < overview.size())
            parts.addAll(overview.subList(skip, Math.min(skip + PAGE_SIZE, overview.size())));
        skip = Math.max(0, skip - overview.size());
        for (Experience fact : selected) {
            if (parts.size() == PAGE_SIZE) break;
            skip = Math.max(0, skip - segments(subject, fact, names, epoch, parts, skip));
        }
        return new Page(at, pages, who, peers.size(), name, relation, parts);
    }

    /** 不在代理对中间断开，也不把句末符号推到下一页开头。 */
    public static boolean closing(int codepoint) {
        return "，。；、：？！…）】》」』”’.,;:!?)]".indexOf(codepoint) >= 0;
    }

    private static int segments(UUID subject, Experience fact, HistoryNames names, long epoch, List<Paragraph> output, int skip) {
        Long death = fact.friendLoss() ? fact.occurredDay() : null;
        String text = fact.text();
        // 确认的双人事实用姓名重组，不按可能很长的旧原文分页。
        if (text.length() <= CHUNK || namedPair(subject, fact)
                && (fact.key().startsWith("social:") || fact.friendLoss())) {
            if (output != null && skip == 0)
                output.add(new Paragraph(eventText(subject, fact, names), epoch, fact.day(), death, false, false));
            return 1;
        }
        int total = 0;
        for (int start = 0; start < text.length();) {
            int end = Math.min(text.length(), start + CHUNK);
            if (end < text.length()) {
                if (Character.isHighSurrogate(text.charAt(end - 1))) end--;
                int at = end;
                while (at > start && closing(text.codePointAt(at))) at = text.offsetByCodePoints(at, -1);
                if (at > start) end = at;
            }
            if (output != null && total >= skip && output.size() < PAGE_SIZE)
                output.add(new Paragraph(text.substring(start, end), epoch, fact.day(), death, start != 0));
            total++;
            start = end;
        }
        return total;
    }
}
