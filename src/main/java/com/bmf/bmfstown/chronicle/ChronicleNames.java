package com.bmf.bmfstown.chronicle;

import com.bmf.bmfstown.book.BookDraft;
import com.bmf.bmfstown.book.SpecialBookRegistry;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import javax.annotation.Nullable;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 镇志文本用的中文专名。
 *
 * <p>镇志写的是给玩家看的既成事实：不能在写入那一刻把
 * {@code book.bmfstown.horror.man_in_fog.name} 这种键名记进档，也不能用
 * “一本恐怖故事”“一本从未见过的书”这类泛称——读档之后没人知道指的是哪本。
 * 这里一次性从 classpath 读打包内的
 * {@code /assets/bmfstown/lang/zh_cn.json}，按与界面相同的 lang 键取实际中文名；
 * 读不到文件或缺键时回退到 id，保证镇志仍然写得出一条可辨认的条目。
 *
 * <p>为什么不用 {@code Language.getInstance()}：镇志在服务端写入，专用服务器
 * 上未必加载 zh_cn，而且这里要的是落档后稳定的中文事实，不应随客户端语言变化。
 * 所以直接读 jar 内 zh_cn.json 原文一次，之后只查表。
 */
public final class ChronicleNames {

    private static final String LANG_PATH = "/assets/bmfstown/lang/zh_cn.json";

    /** lang 键 → 中文文本；类加载时一次性读入。 */
    private static final Map<String, String> TEXT = load();

    private ChronicleNames() {
    }

    /** lang 键 → 文本；缺键或空值回退 {@code fallback}（通常是 id）。 */
    public static String text(String key, String fallback) {
        String value = TEXT.get(key);
        return value == null || value.isBlank() ? fallback : value;
    }

    /**
     * 特殊书名（与成书题名同源）。
     *
     * <p>隐藏解锁书的成书题名键沿用的是 {@code unlock.*} 解锁 id，而不是登记表
     * 里的奖池 id（见 {@code FinishedBookItem.unlockTitle}），所以这里先按书定
     * 义取对应键，取不到再回退登记表 id。
     */
    public static String bookName(String bookId) {
        return plain(text(bookTitleKey(bookId), bookId));
    }

    public static String bookTitleKey(String bookId) {
        String key = "book.bmfstown.special." + bookId + ".name";
        var book = SpecialBookRegistry.byId(bookId);
        if (book != null && book.draft() instanceof BookDraft.Unlock unlock) {
            key = "book.bmfstown.special." + unlock.unlockId() + ".name";
        }
        return key;
    }

    /** 解锁展示名；{@code displayNameKey} 为空则回退解锁 id。 */
    public static String unlockName(@Nullable String displayNameKey, String id) {
        return plain(displayNameKey == null ? id : text(displayNameKey, id));
    }

    /** 恐怖故事线总名（不带卷号）。 */
    public static String horrorTitle(String lineId) {
        return plain(text("book.bmfstown.horror." + lineId + ".name", lineId));
    }

    /**
     * 恐怖手记第 {@code chapter} 格的实际书名。
     *
     * <p>该格在 lang 里声明了专属名时直接用（如《雾中人》第 5 格那页不带卷号的
     * 打断），否则拼成“总名·第N卷”——与 {@code FinishedBookItem.unlockTitle}
     * 同口径，镇志不另造一套命名。
     */
    public static String horrorVolumeTitle(String lineId, int chapter) {
        String own = TEXT.get("book.bmfstown.horror." + lineId + ".ch" + chapter + ".untitled");
        if (own != null && !own.isBlank()) {
            return plain(own);
        }
        String volume = String.format(Locale.ROOT,
                text("book.bmfstown.horror.volume", "·第%d卷"), chapter);
        return horrorTitle(lineId) + volume;
    }

    /** 去掉自带的成对书名号：《X》→X，避免调用方再包一层变成《《X》》。 */
    private static String plain(String value) {
        String out = value == null ? "" : value.trim();
        while (out.startsWith("《")) {
            out = out.substring(1).trim();
        }
        while (out.endsWith("》")) {
            out = out.substring(0, out.length() - 1).trim();
        }
        return out;
    }

    /** 读 classpath 上的 zh_cn.json；任何失败都返回空表，由 {@link #text} 回退 id。 */
    private static Map<String, String> load() {
        try (InputStream in = ChronicleNames.class.getResourceAsStream(LANG_PATH)) {
            if (in == null) {
                return Map.of();
            }
            JsonObject root = new Gson().fromJson(
                    new InputStreamReader(in, StandardCharsets.UTF_8), JsonObject.class);
            if (root == null) {
                return Map.of();
            }
            Map<String, String> out = new HashMap<>();
            for (Map.Entry<String, JsonElement> entry : root.entrySet()) {
                JsonElement value = entry.getValue();
                // 正文页存在字符串数组，镇志只用字符串条目
                if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
                    out.put(entry.getKey(), value.getAsString());
                }
            }
            return Map.copyOf(out);
        } catch (Exception ignored) {
            return Map.of(); // 读不到 = 全部回退 id，镇志不因缺 lang 崩
        }
    }
}
