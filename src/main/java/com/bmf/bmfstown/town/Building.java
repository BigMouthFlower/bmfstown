package com.bmf.bmfstown.town;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;

import javax.annotation.Nullable;
import java.util.UUID;

/**
 * 一栋玩家登记的<b>建筑</b>：名字 + 形状 + 归属城镇。
 *
 * <h2>与 {@link TownZone} 的区别（这是刻意分成两套的）</h2>
 * <table>
 *   <tr><th></th><th>TownZone（功能区）</th><th>Building（建筑）</th></tr>
 *   <tr><td>形状</td><td>AABB 最小/最大角</td><td>体素位图 {@link BuildingShape}</td></tr>
 *   <tr><td>怎么来</td><td>魔杖点两个角</td><td>点一个点，算法自动扫</td></tr>
 *   <tr><td>语义</td><td>"这是住宅/图书馆/酒馆"</td><td>"这是老王的作坊"</td></tr>
 *   <tr><td>能干什么</td><td>职业真的在里面干活</td><td>只有名字和形状，NPC 能查到</td></tr>
 * </table>
 * <b>两套完全独立、并存</b>（用户 2026-11-29 拍板）。建筑不占用功能区的语义，
 * 一栋楼可以同时被登记为建筑和住宅；一个建筑也可以不是任何功能区。
 * 这样第一版改动面最小，也不会碰到职业区那套已经稳定跑了一年的逻辑。
 *
 * <h2>story 字段：2026-11-29 起真的用上了</h2>
 * 建这个类时按"名字必填、故事留空"的纪律把字段、存档、下发通道全建好，
 * 一个字不填。现在用户提了手动编辑 + 名字/描述，{@code story} 正好接上：
 * <b>由玩家在确认时填、之后可改</b>。
 *
 * <p>仍然不变的铁律：<b>默认值是空字符串，绝不预填任何示例文案</b>。
 * 内容只能来自玩家（与墓志铭同一条纪律）。
 */
public record Building(UUID id, String name, UUID townId, String dimension,
                       BuildingShape shape, String story, long createdAt) {

    /**
     * 名字长度上限。与 {@code TownManager.MAX_NAME_LENGTH} 一致，
     * 保证手册里两者并排不会错行。
     */
    public static final int MAX_NAME_LENGTH = 24;

    /**
     * 故事长度上限。
     *
     * <h2>为什么从 512 提到 2000（用户 2026-11-29）</h2>
     * 用户原话："我觉得少了点，没必要很吝啬，字符串类型也没有这么低的限制对吧。"
     * 说得对——512 是一段半的量，写"这栋楼是谁、为什么这么建"根本不够。
     *
     * <p><b>但真正的瓶颈不是这个常量，是手册同步包</b>：
     * {@code HandbookSyncPayload} 是<b>整包一个字符串</b>，上限 32767
     * <b>字节</b>（中文 3 字节/字）。story 若继续塞在 blob 里，
     * 几栋楼就能把它撑爆，然后<b>整个手册一起变空</b>——那是个会出事的结构问题。
     *
     * <p>所以 story 已经从 blob 里拿出来，改成<b>按需拉取</b>
     * （{@code BuildingStoryRequestPayload}）。单独一个包发 2000 字 ≈ 6KB，
     * 对现代网络毫无压力，而 blob 反而更小了。
     *
     * <p>2000 个中文大约是一千字故事的三倍余量，够写。
     */
    public static final int MAX_STORY_LENGTH = 2000;

    /** 新建（story 默认空）。 */
    public static Building create(String name, UUID townId, String dimension,
                                  BuildingShape shape) {
        return create(name, "", townId, dimension, shape);
    }

    /** 新建（带描述）。 */
    public static Building create(String name, String story, UUID townId,
                                  String dimension, BuildingShape shape) {
        return new Building(UUID.randomUUID(), name, townId, dimension,
                shape, story == null ? "" : story, System.currentTimeMillis());
    }

    /** 这块位置是否在建筑内（逐格判定，不是包围盒）。 */
    public boolean contains(BlockPos pos) {
        return shape.contains(pos);
    }

    /** 手册里显示的尺寸，如 "20x8x20 (1240 格)"。 */
    public String sizeText() {
        return shape.sizeText() + " (" + shape.count() + " 格)";
    }

    // ==========================================================
    //  NBT
    // ==========================================================

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("Id", id);
        tag.putString("Name", name);
        tag.putUUID("Town", townId);
        tag.putString("Dim", dimension);
        tag.putLong("Created", createdAt);
        if (!story.isEmpty()) {
            tag.putString("Story", story);
        }
        tag.put("Shape", shape.save());
        return tag;
    }

    /**
     * 读档。形状坏了（位图长度不符）返回 null，调用方跳过这栋，
     * 不让半张位图当形状用。
     */
    @Nullable
    public static Building load(CompoundTag tag) {
        if (!tag.hasUUID("Id") || !tag.hasUUID("Town") || !tag.contains("Shape")) {
            return null;
        }
        BuildingShape shape = BuildingShape.load(tag.getCompound("Shape"));
        if (shape == null) {
            return null;
        }
        return new Building(
                tag.getUUID("Id"),
                tag.getString("Name"),
                tag.getUUID("Town"),
                tag.getString("Dim"),
                shape,
                tag.getString("Story"),
                tag.getLong("Created"));
    }
}