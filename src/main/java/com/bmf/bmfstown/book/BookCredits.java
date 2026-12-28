package com.bmf.bmfstown.book;

import com.bmf.bmfstown.ModDataComponents;
import com.bmf.bmfstown.ModItems;
import com.bmf.bmfstown.entity.Resident;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.UUIDUtil;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

/**
 * 作者名字仍由 BookContent 持有。这里按相同顺序补稳定身份，不按名字合并同名居民。
 * 旧署名不反查同名实体，用空身份占位；抄写者只指当前这册，永不加入作者链。
 */
public record BookCredits(List<UUID> authorIds, UUID scribeId, String scribe) {
    private static final UUID UNKNOWN = new UUID(0, 0);
    public static final Codec<BookCredits> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            UUIDUtil.CODEC.listOf().fieldOf("AuthorIds").forGetter(BookCredits::authorIds),
            UUIDUtil.CODEC.optionalFieldOf("ScribeId", UNKNOWN).forGetter(BookCredits::scribeId),
            Codec.STRING.optionalFieldOf("Scribe", "").forGetter(BookCredits::scribe)
    ).apply(instance, BookCredits::new));

    public BookCredits {
        authorIds = List.copyOf(authorIds);
    }

    public record Byline(List<String> names, BookCredits credits) {
        private void put(ItemStack stack, BookContent book) {
            stack.set(ModDataComponents.BOOK_CONTENT.get(), book.withAuthors(names));
            stack.set(ModDataComponents.BOOK_CREDITS.get(), credits);
            if (!credits.scribe().isEmpty()) stack.set(ModDataComponents.BOOK_COPIED.get(), true);
        }
    }

    /** 不修改旧物品。只在旧抄本有证据时拆出末位；无从区分的老署名原样保留。 */
    public static Byline read(ItemStack stack, BookContent book) {
        List<String> names = book.authors();
        BookCredits credits = stack.get(ModDataComponents.BOOK_CREDITS.get());
        if (credits != null) {
            if (credits.authorIds().size() != names.size()) {
                credits = new BookCredits(Collections.nCopies(names.size(), UNKNOWN), credits.scribeId(), credits.scribe());
            }
            return new Byline(names, credits);
        }
        // 老版出版会漏传 BOOK_COPIED。非实践书的卡点解除标志只可能来自抄写。
        boolean copied = Boolean.TRUE.equals(stack.get(ModDataComponents.BOOK_COPIED.get()))
                || (book.checkpointPassed() && !(book.draft() instanceof BookDraft.Perk));
        String scribe = "";
        if (copied && !names.isEmpty()) {
            scribe = names.getLast();
            // 自抄的老书可能只有一位署名，不能删掉唯一作者。
            if (names.size() > 1) names = List.copyOf(names.subList(0, names.size() - 1));
        }
        return new Byline(names, new BookCredits(Collections.nCopies(names.size(), UNKNOWN), UNKNOWN, scribe));
    }

    public static void beginOriginal(ItemStack stack, Resident writer) {
        stack.set(ModDataComponents.BOOK_CREDITS.get(), new BookCredits(List.of(writer.getUUID()), UNKNOWN, ""));
    }

    /** 抄写只保留底本作者，不从上一次抄写者或本镇特性追加名字。 */
    public static BookContent beginCopy(ItemStack stack, ItemStack source, Resident writer, long target,
                                        boolean annotated) {
        BookContent base = source.get(ModDataComponents.BOOK_CONTENT.get());
        Byline inherited = read(source, base);
        stack.set(ModDataComponents.BOOK_COPIED.get(), true);
        stack.set(ModDataComponents.BOOK_CREDITS.get(), new BookCredits(inherited.credits().authorIds(),
                writer.getUUID(), writer.getName().getString()));
        return new BookContent(writer.getIdentity().townId(), inherited.names(), base.draft(),
                0L, target, true, annotated || base.annotated());
    }

    /** 只有真正贡献进度才记续作者。把书稿搁进别人槽中、取走或交给他人上架均不算。 */
    public static void contributed(ItemStack wip, Resident writer) {
        UUID id = writer.getUUID();
        BookCredits known = wip.get(ModDataComponents.BOOK_CREDITS.get());
        if (known != null && (known.scribe().isEmpty()
                ? known.authorIds().contains(id) : known.scribeId().equals(id))) return;

        BookContent book = wip.get(ModDataComponents.BOOK_CONTENT.get());
        Byline line = read(wip, book);
        String name = writer.getName().getString();
        if (!line.credits().scribe().isEmpty()) {
            new Byline(line.names(), new BookCredits(line.credits().authorIds(), id, name)).put(wip, book);
            return;
        }
        var names = new ArrayList<>(line.names());
        var ids = new ArrayList<>(line.credits().authorIds());
        // 旧手稿只有名字。当前实际在写的同名者沿用已有署名，不能凭名字绑定旧身份。
        int old = names.indexOf(name);
        if (old >= 0 && ids.get(old).equals(UNKNOWN)) return;
        names.add(name);
        ids.add(id);
        new Byline(names, new BookCredits(ids, UNKNOWN, "")).put(wip, book);
    }

    /** Personal progression after exactly one actual finished volume. Discovery and settlement-wide
     * recipe unlocks belong only to local publication, never to a guest's private writing. */
    public static void creditWriter(Resident writer,BookContent content) {
        var scholar=com.bmf.bmfstown.entity.profile.ProfessionType.SCHOLAR;
        int xp=content.draft() instanceof BookDraft.Idle ?
                com.bmf.bmfstown.config.Config.SCHOLAR_XP_PER_IDLE_BOOK.get() :
                com.bmf.bmfstown.config.Config.SCHOLAR_XP_PER_SPECIAL_BOOK.get();
        KnowledgeWork.completed(writer,scholar);
        writer.addSkillXp(scholar.mainSkill(),xp);
        if(writer.hasPerk(com.bmf.bmfstown.entity.profile.Perks.NODE_S_ADEPT,"dialectics")
                && content.draft() instanceof BookDraft.Perk perk) {
            var profession=KnowledgeBooks.bestDiscipline(perk,writer);
            if(profession.isReal() && profession.mainSkill()!=null)writer.addSkillXp(profession.mainSkill(),xp);
        }
    }

    /** 只在学者完整出版入口调用。不从槽位猜稿件类型，不在打开、读档或复制时重抽。 */
    public static ItemStack finish(ItemStack wip, ServerLevel level, Resident writer) {
        BookContent book = wip.get(ModDataComponents.BOOK_CONTENT.get());
        if (book == null || !book.isFinished() || !wip.is(ModItems.WRITING_BOOK.get())) return ItemStack.EMPTY;
        Byline line = read(wip, book);
        ItemStack finished = new ItemStack(ModItems.FINISHED_BOOK.get());
        if (line.credits().scribe().isEmpty() && !Boolean.TRUE.equals(wip.get(ModDataComponents.BOOK_COPIED.get()))) {
            var names = new ArrayList<>(line.names());
            var ids = new ArrayList<>(line.credits().authorIds());
            var seen = new HashSet<>(ids);
            var legacy = new HashSet<String>();
            for (int i = 0; i < ids.size(); i++) if (ids.get(i).equals(UNKNOWN)) legacy.add(names.get(i));
            SecondAuthors.get(level).contributors(level, writer).forEach((id, name) -> {
                if (seen.add(id) && !legacy.remove(name)) {
                    ids.add(id);
                    names.add(name);
                }
            });
            line = new Byline(names, new BookCredits(ids, UNKNOWN, ""));
        }
        line.put(finished, book);
        if (line.credits().scribe().isEmpty() && !Boolean.TRUE.equals(wip.get(ModDataComponents.BOOK_COPIED.get())))
            com.bmf.bmfstown.town.ForeignCulture.published(finished, level);
        else com.bmf.bmfstown.town.ForeignCulture.finishedCopy(wip, finished, level);
        return finished;
    }
}
