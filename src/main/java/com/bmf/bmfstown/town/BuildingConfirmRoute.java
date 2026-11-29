package com.bmf.bmfstown.town;

import javax.annotation.Nullable;
import java.util.UUID;

/**
 * 命名屏的<b>用途判定</b>——一个纯函数，专门为了能被测试覆盖。
 *
 * <h2>为什么这东西值得单独一个类（2026-11-29 死循环事故）</h2>
 * 事故现象：玩家确认登记，界面一闪回到预览，<b>建筑永远登不上</b>，
 * 再确认再回到预览，无限循环。
 *
 * <p>根因是"这个屏提交哪个包"这件事，早先由 <b>static 字段</b>
 * （{@code editingTargetId}）决定，而这个字段只在「编辑资料」路径被赋值、
 * <b>没有任何地方清它</b>。于是：
 * <ol>
 *   <li>玩家点过一次「编辑资料」→ {@code editingTargetId = "uuid-A"}</li>
 *   <li>之后新建登记，点确认 → {@code save()} 看到 id 非空 →
 *       发 {@code BuildingEditPayload("uuid-A")}（"改 A 号楼的资料"）</li>
 *   <li>服务端走 {@code editBuilding}，<b>只改名字描述、不结束会话</b></li>
 *   <li>客户端关屏 → 会话还活着 → 回到预览 → 玩家再确认 → 回到第 2 步</li>
 * </ol>
 *
 * <p><b>这类 bug 测试最难抓也最该抓</b>：每一段代码单看都对，
 * 错的是"状态活了多久"。GameTest 跑不到客户端 GUI，但可以把
 * <b>判定规则</b>抽出来：
 *
 * <ul>
 *   <li>会话有 {@code editingId} + 客户端传来的 id 一致 → 编辑形状后确认（走确认包）；</li>
 *   <li>会话没有 {@code editingId} → 新建（走确认包）；</li>
 *   <li>纯改资料（{@code profileOnly}）→ 走编辑包，<b>且必须结束会话</b>。</li>
 * </ul>
 *
 * <p>这个类<b>不碰任何静态状态</b>：它的输入全部来自参数。
 * 这就是那次事故的教训——判定"该干什么"不能读一个活得比玩家意图更久的字段。
 */
public final class BuildingConfirmRoute {

    private BuildingConfirmRoute() {
    }

    /** 提交哪条服务端路径。 */
    public enum Route {
        /** 新建一栋楼（会话没有 editingId）。 */
        CREATE,
        /** 替换会话里那栋楼（编辑形状后确认）。 */
        REPLACE,
        /** 只改名字与描述，形状不动。 */
        PROFILE_ONLY
    }

    /**
     * 判定这次"确认"该走哪条路。
     *
     * @param sessionEditingId 会话里记的"正在编辑哪栋"；null = 新建
     * @param profileOnly      这次是纯改资料（从手册「编辑资料」进来的）
     * @param submittedId      纯改资料时，客户端带上来的建筑 id；其余情况忽略
     */
    public static Route route(@Nullable UUID sessionEditingId, boolean profileOnly,
                              @Nullable String submittedId) {
        if (profileOnly) {
            // 改资料必须带 id，否则无从下手——调用方应在此之前就拦住。
            // 这里返回 PROFILE_ONLY 由上层校验 submittedId，不在这里静默降级：
            // 静默降级会变成"想改资料结果新建了一栋"，比报错糟得多。
            return Route.PROFILE_ONLY;
        }
        return sessionEditingId == null ? Route.CREATE : Route.REPLACE;
    }

    /**
     * <b>只有确认路径会结束会话</b>，而纯改资料<b>也必须结束</b>。
     *
     * <h2>为什么这条要单独抽出来（就是它没被保证，才有那个死循环）</h2>
     * 会话不结束 = 客户端一直停在预览态 = 玩家以为"确认没生效"。
     * 早先 {@code editBuilding}（纯改资料）不碰会话，因为它是从手册进来的、
     * 当时本来就没有会话。后来它被命名屏复用了，这个前提就<b>不成立了</b>，
     * 于是它成了唯一一条"提交成功却不收尾"的路径。
     *
     * <p>所以规则写死在这里：<b>任何一次提交成功都必须结束会话</b>。
     * 返回 true 的调用方有义务 {@code BuildingSessions.cancel(...)} +
     * 下发 {@code sendBuildingSync(player, false, "")}。
     */
    public static boolean endsSession(Route route) {
        return switch (route) {
            // 三种都必须收尾。写成 switch 而不是 "return true" 是为了：
            // 将来加新路径时编译器会在这里强制你想一遍该不该收尾。
            case CREATE, REPLACE, PROFILE_ONLY -> true;
        };
    }
}