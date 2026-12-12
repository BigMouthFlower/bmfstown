package com.bmf.bmfstown.book;

import com.bmf.bmfstown.chronicle.Chronicle;
import com.bmf.bmfstown.chronicle.ChronicleNames;
import com.bmf.bmfstown.unlock.UnlockNotices;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;

import java.util.UUID;

/**
 * 特殊书广播（v0.10.4 学识制配套，用户定稿的两条事件）：
 *
 * <h2>① 发现（永久闩锁，同镇只播一次）</h2>
 * 学者<b>写出</b>一本特殊书的瞬间（或有人学成一本从未发现过的书——
 * 管理员刷书等边缘）。视觉与解锁公告同一套语言："已发现「书籍」《X》"；
 * 闩锁在 {@link BookPoolState} 的 per-town {@code discovered} 集合里，
 * 正常游玩永不重播。
 *
 * <h2>② 学会（每次都播）</h2>
 * 任何人学成一本特殊书："「张三」学会了《X》"——知识在镇上传开是
 * 公共事件，没有"只播一次"的语义。
 *
 * <p>两条都不走解锁登记表——书本的"发现/学会"与解锁树是两个维度，
 * 注册成 unlock 定义会污染解锁树 UI 与前置连锁。
 */
public final class BookBroadcast {

    private BookBroadcast() {
    }

    /** 发现广播：同镇首次返回 true 并公告，否则静默。 */
    public static boolean discovered(ServerLevel level, UUID townId, String bookId) {
        if (townId == null || bookId == null
                || SpecialBookRegistry.byId(bookId) == null) {
            return false;
        }
        if (!BookPoolState.get(level).markDiscovered(townId, bookId)) {
            return false; // 已发现过：永久闩锁，不重播
        }
        UnlockNotices.gained(level, townId, "book",
                Component.translatable("book.bmfstown.special." + bookId + ".name"), true);
        Chronicle.add(level, townId, "book:" + bookId, "解锁",
                "镇上第一次出现了《" + ChronicleNames.bookName(bookId) + "》", null, null);
        return true;
    }

    /** 学会广播：谁学成都有（无闩锁）。 */
    public static void learned(ServerLevel level, UUID townId, String learnerName, String bookId) {
        if (bookId == null || SpecialBookRegistry.byId(bookId) == null) {
            return;
        }
        UnlockNotices.learned(level, townId, learnerName,
                Component.translatable("book.bmfstown.special." + bookId + ".name"));
    }
}
