package com.bmf.bmfstown.menu;

import com.bmf.bmfstown.entity.profile.ResidentEfficiency;
import com.bmf.bmfstown.town.TownMembership;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.book.BookContent;
import com.bmf.bmfstown.network.ModNetworking;
import com.bmf.bmfstown.network.EfficiencyPayload;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.ResidentInventory;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.Mth;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ProjectileWeaponItem;
import net.neoforged.neoforge.common.ItemAbilities;
import org.jetbrains.annotations.Nullable;

/**
 * 镇民面板的容器菜单。
 *
 * <h2>这个类在做什么</h2>
 * Minecraft 的界面（GUI）分两层：
 * <ul>
 *   <li><b>Menu</b>（本类）—— 逻辑层，只管"有哪些格子、点击怎么处理"，
 *       <b>服务端和客户端各有一份</b>，靠 {@code clickMenuButton} / 槽位同步保持一致</li>
 *   <li><b>Screen</b>（{@link com.bmf.bmfstown.client.ResidentScreen}）—— 绘制层，
 *       只在客户端存在，负责画背景、文字、图标</li>
 * </ul>
 * 分开的理由是：服务端没有图形界面，但必须独立校验每一次点击是否合法
 * （否则改客户端就能无限刷物品）。
 *
 * <h2>资料页槽位布局</h2>
 * 装备行右侧为镇民背包标题，其下是 3×9 格镇民背包、资料文字、物品栏标题、
 * 3×9 格玩家背包及快捷栏。资料页和学者工作页共用玩家槽位。
 *
 * <p>装备行 6 格从左到右是：主手、副手、头盔、胸甲、护腿、靴子。
 * 顺序按"战斗相关在前"排，因为卫士最常用的就是武器。
 *
 * <p><b>历史教训</b>：最初背包 y=84、状态文字 y=102、玩家背包 y=134，
 * 三段互相重叠——物品画在文字上、你的背包和镇民背包混在一起，
 * 看起来"哪里都能放曲奇"。所有 y 现在都由常量链推导，不再手填死数。
 */
public class ResidentMenu extends AbstractContainerMenu {

    // ==========================================================
    //  布局常量（Screen 里也要用，所以是 public）
    // ==========================================================

    /** 面板主区域左上角的 x（相对 GUI 左上角）。 */
    public static final int PANEL_X = 8;
    /**
     * 面板主区域左上角的 y（= 装备行的 y）。
     *
     * <p>v0.5 取 16：面板标题删除（名字挪进状态区、页签占面板顶部）后
     * 内容整体上提，给底部省垂直空间——整个 GUI 高度曾因此超出小窗口。
     */
    public static final int PANEL_Y = 16;

    /** 装备槽每格边长。 */
    public static final int SLOT_SIZE = 18;

    /** 镇民背包第一行的 y。装备行占 18px，留 6px 间隔。 */
    public static final int BAG_Y = PANEL_Y + SLOT_SIZE + 6;

    /** 状态文字（名字/生命/饥饿/心情…）第一行的 y。背包 3 行结束于 94，留 6px 间隔。 */
    public static final int STATS_Y = BAG_Y + 3 * SLOT_SIZE + 6;

    /** 资料页与工作页共用的纵向预算；改行文不应移动实际槽位。 */
    public static final int STAT_LINES = 8;
    public static final int INFO_LINE = 10;
    public static final int PLAYER_INV_Y = STATS_Y + STAT_LINES * INFO_LINE + 6;

    /** 资料页：年龄与在镇同排，特性与伪装按钮沿用原来的最后一行。 */
    public static final int INFO_AGE_Y = STATS_Y + 5 * INFO_LINE;
    public static final int INFO_TRAIT_Y = INFO_AGE_Y + INFO_LINE;
    public static final int INFO_INV_LABEL_Y = PLAYER_INV_Y - 12;

    /** 玩家快捷栏的 y。玩家背包 3 行之后空 4px。 */
    public static final int HOTBAR_Y = PLAYER_INV_Y + 3 * SLOT_SIZE + 4;

    /**
     * 装备槽在 {@code slots} 列表里的起始索引。
     * 前 6 个是装备，接下来 27 个是背包，最后 36 个是玩家背包。
     */
    public static final int EQUIP_START = 0;
    public static final int BAG_START = 6;
    public static final int PLAYER_INV_START = BAG_START + ResidentInventory.SIZE;

    /** 装备行的顺序。枚举顺序即视觉顺序。 */
    public static final EquipmentSlot[] EQUIP_ORDER = {
            EquipmentSlot.MAINHAND,
            EquipmentSlot.OFFHAND,
            EquipmentSlot.HEAD,
            EquipmentSlot.CHEST,
            EquipmentSlot.LEGS,
            EquipmentSlot.FEET
    };

    /** 整个 GUI 宽度，Screen 画背景用。 */
    public static final int GUI_WIDTH = 176;

    /** 装备行与背包之间只有 6 像素，背包标题改用装备行右侧的空位。 */
    public static final int BAG_LABEL_X = PANEL_X + EQUIP_ORDER.length * SLOT_SIZE + 3;
    public static final int BAG_LABEL_Y = PANEL_Y + 4;

    /**
     * 整个 GUI 高度。
     * 快捷栏底边 = HOTBAR_Y + 18，再留 4px 边距。
     * 由常量链推导，不手填死数——改任何一个间距都会自动跟着变。
     */
    public static final int GUI_HEIGHT = HOTBAR_Y + SLOT_SIZE + 4;

    /**
     * 玩家背包区贴图的横向起点（相对 GUI 左边）。
     *
     * <p>原版 inventory.png 里背包凹槽从贴图 x=7 开始，而格子中心在 GUI x=8+18n。
     * 我们的格子就摆在 {@link #PANEL_X}=8，所以贴图要往左挪 1px 去对齐格子，
     * <b>而不是</b>把格子往右挪——格子坐标一改，点击判定和显示就会错位。
     */
    public static final int PLAYER_AREA_X = PANEL_X;

    // ==========================================================
    //  数据槽（状态数值的实时同步）
    // ==========================================================

    /**
     * 数据槽索引：血量（半颗心为单位，×2 存整数）。
     *
     * <p>为什么乘 2：{@code ContainerData} 只能传 int，而血量是 float
     * （还有 0.5 的奇数档）。×2 之后 0.5 也丢不了精度，
     * 客户端显示时再除回去。
     */
    public static final int DATA_HEALTH = 0;
    /** 数据槽索引：饥饿值（0~20）。 */
    public static final int DATA_HUNGER = 1;
    /** 数据槽索引：心情（0~100）。 */
    public static final int DATA_MOOD = 2;
    /** 数据槽索引：工作模式（{@code WorkMode.ordinal()}：0 无 / 1 跟随 / 2 站岗）。 */
    public static final int DATA_WORKMODE = 3;
    /**
     * 数据槽索引：战士武器偏好（{@code WeaponPref.ordinal()}：
     * 0 剑 / 1 斧 / 2 重锤 / 3 无偏好）。
     */
    public static final int DATA_WEAPONPREF = 4;
    /** 数据槽总数。客户端和服务端必须一致，否则索引会错位。
     *  （工人状态行改走实体同步通道 DATA_WORKER_STATUS——数据槽实测不可靠。） */
    public static final int DATA_ARMOR_APPEARANCE = 5;
    public static final int DATA_COUNT = 6;

    // ==========================================================
    //  菜单按钮（归属城镇，v0.5）
    // ==========================================================

    /** 按钮编号：解除归属，镇民回到"自由身"。也是列表的第 0 项。 */
    public static final int BTN_UNASSIGN = 0;

    // ==========================================================
    //  客户端页状态（配合 Slot.isActive 做真正的"页面开关"）
    // ==========================================================

    /** 页编号：资料页（装备 + 背包 + 状态）。 */
    public static final int PAGE_INFO = 0;
    /** 页编号：归属页（城镇列表）。 */
    public static final int PAGE_TOWN = 1;
    /** 页编号：工作页（职业分配 + 战士工作模式）。 */
    public static final int PAGE_WORK = 2;
    /** 页编号：喜好页（口味 + 好恶职业一览，v0.7.1 拆页后不再带想法）。 */
    public static final int PAGE_HOBBY = 4;
    /** 页编号：想法页（心情想法日志，整页深色列表，v0.7.1 从喜好页拆出）。 */
    public static final int PAGE_THOUGHTS = 5;

    /** 知识页（v0.11 学者）：书槽/已学列表/研读进度。 */
    public static final int PAGE_KNOWLEDGE = 6;

    /**
     * 履历页（2026-11-28）：在镇多久 + 一生干了多少活。
     *
     * <p><b>为什么插在工作页后面</b>：页编号与页签顺序一致，而"工作"和"履历"
     * 说的是一件事的两面（现在在做什么 / 一共做过多少）。中间插页会推后
     * HOBBY/THOUGHTS/KNOWLEDGE 的编号——三处 switch 都是按常量写的，不受影响，
     * 但外部若有人存了裸数字（没有）会错位，所以只在这里插一次、以后只 append。
     *
     * <p><b>履历数据走自己的网络包，不进快照</b>：统计项会越做越多（每加一种职业
     * 就多几条），塞进 {@code ResidentSnapshot} 等于让每次名字/心情同步都拖着
     * 一整张统计表走。而且履历页是<b>打开时才需要</b>的按需数据，不是随帧同步的活状态。
     */
    public static final int PAGE_STATS = 3;

    // ==========================================================
    //  页签几何（Screen 画，GameTest 校验；常量放这里是为了"只有一份"）
    // ==========================================================

    /** 页签带起点（相对 GUI 左边）。 */
    public static final int TAB_START_X = 6;
    /** 相邻页签之间的缝（px）。 */
    public static final int TAB_GAP = 2;

    /**
     * 页签宽度（px），下标即页编号。
     *
     * <p><b>七个页签必须塞进面板宽度 176px。</b>起点 x=6，每片后面留 2px 缝：
     * 总宽 = 6 + Σw + 2×(n−1) = 6 + Σw + 12 ≤ 176 ⇒ Σw ≤ 158。
     * 实测 23×6 + 20 = 158，右缘正好落在 176，零余量但也零溢出。
     *
     * <p>⚠ 之前是 {34,30,30,30,30,30}，六个页签算下来右缘 200，
     * <b>已经溢出面板 24px</b>——只是浅色页签压在浅灰右上角、不显眼才没人报。
     * 加到第七个必须一并收窄，否则溢出 44px 会明显跑到面板外面（坑83）。
     *
     * <p><b>为什么放 {@code ResidentMenu} 而不是 {@code ResidentScreen}</b>：
     * 只有放这里 GameTest 才能读到<b>真常量</b>。原先 {@code tabWidthsFitPanel}
     * 在测试里复刻了一份算式，改了真数组测试照样绿——坑72 的原型。
     */
    public static final int[] TAB_WIDTHS = {23, 23, 23, 23, 23, 23, 20};

    /** 页签带右缘（相对 GUI 左边）。用例断言的唯一口径。 */
    public static int tabsRightEdge() {
        int total = TAB_START_X;
        for (int i = 0; i < TAB_WIDTHS.length; i++) {
            total += TAB_WIDTHS[i];
            if (i < TAB_WIDTHS.length - 1) {
                total += TAB_GAP;
            }
        }
        return total;
    }

    // ==========================================================
    //  履历页纵向账（与上面页签同一理由：常量放这里用例才读得到）
    // ==========================================================

    /** 履历页统计区可见行数（超出由服务端裁掉，客户端不滚）。 */
    public static final int STATS_VISIBLE_ROWS = 12;
    /**
     * 履历页头部行数：名字 + 年龄 + 生日 + 在镇。
     *
     * <p>⚠ 2026-11-28 换过一次内容但<b>行数没变</b>（原本是
     * 名字 + 活了 + 在镇 + 年龄）："活了多久"那一栏被<b>删掉</b>换成了生日，
     * 因为年龄已经答了同一个问题（#148，用户第二次打回）。
     * 所以这里的 4 依然成立——但<b>别把"行数没变"当成"内容也没变"</b>。
     */
    public static final int STATS_HEADER_ROWS = 4;
    /** 履历页分隔线的上留白（px）。 */
    public static final int STATS_DIVIDER_TOP = 2;
    /** 履历页分隔线的下留白（px）。 */
    public static final int STATS_DIVIDER_BOTTOM = 4;
    /** 履历页头部与统计区之间的分隔总高：上留 + 线 1px + 下留。 */
    public static final int STATS_DIVIDER_H =
            STATS_DIVIDER_TOP + 1 + STATS_DIVIDER_BOTTOM;
    /** 履历页行高（px）。 */
    public static final int STATS_ROW_H = 13;
    /** 履历页底部留白。 */
    public static final int STATS_BOTTOM_PAD = 6;

    /**
     * 履历页面板高度。<b>必须由内容算出来，不能拍一个数。</b>
     *
     * <p>纵向账：起始 `PANEL_Y + 2` → 头部 {@link #STATS_HEADER_ROWS} 行 →
     * 分隔 {@link #STATS_DIVIDER_H}px → 统计 {@link #STATS_VISIBLE_ROWS} 行 →
     * 底留 {@link #STATS_BOTTOM_PAD}px。实测 239。
     *
     * <p>⚠ 初版写成 `PANEL_Y + 12*13 + 6` = **178**，只算统计行、
     * 把 4 行头部漏在外面 ⇒ 最后两三行统计画到面板外（深灰字落在更深背景上，
     * 不刺眼但确实丢了）。这与页签溢出同源（坑83）：**面板高度是各段的账，不是拍脑袋**。
     */
    public static final int STATS_GUI_HEIGHT = STATS_CONTENT_BOTTOM() + STATS_BOTTOM_PAD;

    /** 履历页内容顶边的偏移（相对面板顶）。绘制与算式共用这一个数。 */
    public static final int STATS_TOP_PAD = 2;

    /** 履历页内容底边（相对 GUI 顶）。用例断言"内容不超面板"用它。 */
    public static int STATS_CONTENT_BOTTOM() {
        return PANEL_Y + STATS_TOP_PAD
                + STATS_HEADER_ROWS * STATS_ROW_H
                + STATS_DIVIDER_H
                + STATS_VISIBLE_ROWS * STATS_ROW_H;
    }

    /**
     * 客户端当前页（0=资料页）。
     *
     * <h2>为什么是 static、为什么服务端永远是 0</h2>
     * {@code Slot.isActive()} 里没有回指 Menu 的通道，槽位要感知页状态
     * 只能走静态量。它<b>只代表客户端的视觉状态</b>：服务端从不写它，
     * 永远停在资料页 → 服务端所有槽位永远激活，逻辑零影响；
     * 客户端切到归属页时，上板槽位 {@code isActive()} 返回 false，
     * 原版会跳过它们的渲染、悬停高亮、tooltip 和点击——
     * 是"关闭第一页"而不是"把第一页盖住"。
     *
     * <p>同一时刻只有一个容器界面在前台，静态量不会串台。
     */
    public static int CLIENT_PAGE = PAGE_INFO;

    /**
     * 按钮编号基准：分配城镇 = 100 + 城镇下标。
     *
     * <p>为什么用下标而不是 UUID：容器按钮协议只能传 int。
     * 下标能这么用的前提是<b>两边的列表顺序一致</b>——服务端和客户端
     * 都按 {@code allTowns()}（按创建时间排序）+ 本维度过滤来列，
     * 同一份数据源跑同一段排序，顺序天然一致。
     *
     * <p>防御：下标越界时服务端静默忽略（列表可能刚变过），
     * 不会崩也不会绑错镇。
     */
    public static final int BTN_ASSIGN_BASE = 100;

    // ==========================================================
    //  菜单按钮（住宅分配）
    // ==========================================================

    /** 解除住宅绑定（住宅列表第 0 项）。 */
    public static final int BTN_HOUSING_UNASSIGN = 300;

    /**
     * 按钮编号基准：分配住宅 = 400 + 列表下标。
     *
     * <p>下标口径：客户端列的是"当前归属城镇的全部住宅区，按 {@code Town.zones(HOUSING)}
     * 的原顺序"。服务端必须用同一份数据、同一个顺序重新取一遍，
     * 所以服务端不接收 UUID，只接收下标——和城镇分配同一套约定。
     */
    public static final int BTN_HOUSING_BASE = 400;

    // ==========================================================
    //  菜单按钮（工作页）
    // ==========================================================

    /**
     * 按钮编号：跟随开关。开着 → 关（回 NONE）；关着 → 开（FOLLOW，
     * 目标玩家 = 点击按钮的玩家）。
     */
    public static final int BTN_FOLLOW = 600;

    /**
     * 按钮编号：站岗（选取位置）。服务端对它<b>只做职业校验</b>——
     * 真正进入"选位置"状态是客户端本地行为（关闭界面 + 红色预览），
     * 玩家右键确认后走 {@code WorkGuardPostPayload} 由服务端落账。
     */
    public static final int BTN_GUARD_POST = 601;

    /**
     * 按钮编号：武器偏好循环切换（仅战士有效；每次点击
     * SWORD → AXE → MACE → NONE 循环一档，与学者模式切换同一交互范式）。
     */
    public static final int BTN_WEAPON_PREF = 602;
    public static final int BTN_FREE_PATROL = 603;

    /**
     * 按钮编号基准：分配职业 = 700 + {@code ProfessionType.values()} 下标。
     * 客户端工作页的职业列表与服务端都按 {@code values()} 原顺序列，
     * 下标天然一致（与城镇分配同一套约定）。
     */
    public static final int BTN_PROFESSION_BASE = 700;

    /** 知识页：装备已学书（下标偏移）。 */
    public static final int BTN_KNOWLEDGE_BASE = 800;

    /**
     * 工作页：取走学者写作中的书稿（WIP 书从镇民转移到玩家背包，
     * 组件原样保留——换人/存放即继承进度，v0.11 用户需求）。
     */
    public static final int BTN_TAKE_WIP = 900;

    /**
     * 学者书稿槽坐标（GUI 相对）。真实槽位（不是画的图标）——光标拿起/
     * 放回/Shift 快捷搬运走原版全套语义。v0.10.3 抄书：写作槽与抄写槽
     * 并排（各 18px + 2px 间隔），右侧留给写书/抄书切换按钮。
     */
    public static final int WIP_SLOT_X = ResidentJournalGeometry.WIP_X;
    public static final int COPY_SLOT_X = ResidentJournalGeometry.COPY_X;
    public static final int WIP_SLOT_Y = ResidentJournalGeometry.WIP_Y;

    /** 写作/抄写槽在 {@code slots} 里的菜单下标（构造时最后两个 add）。 */
    public static final int WIP_SLOT_INDEX = PLAYER_INV_START + 36;
    public static final int COPY_SLOT_INDEX = WIP_SLOT_INDEX + 1;

    /** 工作页：写书/抄书模式切换（仅学者；服务端 toggle）。 */
    public static final int BTN_TOGGLE_COPY = 901;


    /** 判别一个槽位是不是学者书稿槽（跨包给 Screen 豁免渲染/点击规则用）。 */
    public static boolean isWipSlot(Slot slot) {
        return slot instanceof WipSlot;
    }


    /**
     * 客户端点了按钮，服务端在这里处理。
     *
     * <p>原版机制：客户端发 {@code ServerboundContainerButtonClickPacket}
     * （由 {@code MultiPlayerGameMode.handleInventoryButtonClick} 触发），
     * 服务端调进本方法。
     *
     * <h2>为什么按钮操作天然安全</h2>
     * 服务端自己查城镇列表、自己按下标取镇，客户端只发一个 int——
     * 没有任何"客户端说了算"的数据。列表刚变过导致下标错位时，
     * 最坏结果是"绑到了列表里另一个真实存在的城镇"，绑不出不存在的东西。
     *
     * @return true 表示按钮被处理（原版约定；返回 false 会踢出玩家，
     *         所以所有未知按钮号都返回 true 并静默忽略）
     */
    @Override
    public boolean clickMenuButton(net.minecraft.world.entity.player.Player player, int id) {
        if (this.resident == null) {
            return true;
        }
        // 防御：只在服务端跑真逻辑
        if (player.level().isClientSide || !(player.level() instanceof net.minecraft.server.level.ServerLevel level)) {
            return true;
        }
        // 访客面板只读，物品交换经商队服务受控执行。菜单按钮会改镇籍、住宅或职业等本地管理状态。
        if (this.resident.getIdentity().isForeignVisitor()) {
            return false;
        }
        com.bmf.bmfstown.town.TownSaveData data = com.bmf.bmfstown.town.TownSaveData.get(level);
        // These buttons manage work, home or membership. Public trade and dialogue do not use them.
        var oldTownId = this.resident.getIdentity().townId();
        if (oldTownId != null) {
            var oldTown = data.findTown(oldTownId);
            if (oldTown != null && !oldTown.canManage(player)) {
                player.displayClientMessage(net.minecraft.network.chat.Component.translatable("member.bmfstown.denied"), true);
                return true;
            }
        }
        // 只给本维度的城镇——跨维度的城镇锁不住镇民，没有意义
        String dim = level.dimension().location().toString();
        java.util.List<com.bmf.bmfstown.town.Town> towns = new java.util.ArrayList<>();
        for (com.bmf.bmfstown.town.Town t : data.allTowns()) {
            if (t.dimension().equals(dim)) {
                towns.add(t);
            }
        }

        if (id == BTN_UNASSIGN) {
            TownMembership.leave(this.resident, player);
            return true;
        }

        // ---- 工作页按钮（600/700+）：必须放在住宅(400+)判断之前，
        // 否则会被 `id >= BTN_HOUSING_BASE` 分支吞掉 ----
        if (id == BTN_FREE_PATROL) {
            if (!this.resident.isWarrior() || oldTownId == null || data.findTown(oldTownId) == null) return false;
            this.resident.setWorkMode(com.bmf.bmfstown.entity.WorkMode.NONE, null, null);
            return true;
        }
        if (id == BTN_FOLLOW) {
            if (!this.resident.isWarrior()) {
                player.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                        "msg.bmfstown.work.need_warrior"), true);
                return true;
            }
            if (this.resident.getWorkMode() == com.bmf.bmfstown.entity.WorkMode.FOLLOW) {
                this.resident.setWorkMode(com.bmf.bmfstown.entity.WorkMode.NONE, null, null);
                player.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                        "msg.bmfstown.work.follow_off", this.resident.getName().getString()), true);
            } else {
                this.resident.setWorkMode(com.bmf.bmfstown.entity.WorkMode.FOLLOW,
                        player.getUUID(), null);
                player.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                        "msg.bmfstown.work.follow_on", this.resident.getName().getString()), true);
            }
            return true;
        }

        if (id == BTN_GUARD_POST) {
            if (!this.resident.isWarrior()) {
                player.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                        "msg.bmfstown.work.need_warrior"), true);
                return true;
            }
            // 职业合法：客户端已经在本地进入"选取岗哨位置"状态，
            // 服务端等 WorkGuardPostPayload 确认包再落账，这里无事可做。
            return true;
        }

        // ---- 工作页：武器偏好循环切换（决策 #49，仅战士；数据槽自动推送新值）----
        // 2026-11-16 实测修订：用户报"点了没反应"——切档后加 actionbar 回显，
        // 一眼确认服务端收到（回显没出现=包没到，出现而按钮不变=显示层问题，
        // 诊断信号二合一）；图标化见 ResidentScreen 战士按钮区。
        if (id == BTN_WEAPON_PREF) {
            if (this.resident.isWarrior()) {
                var pref = this.resident.getJobState().weaponPref().next();
                this.resident.applyWeaponPref(pref);
                player.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                        "msg.bmfstown.work.weapon_pref_set",
                        net.minecraft.network.chat.Component.translatable(
                                "gui.bmfstown.resident.work.weapon."
                                        + pref.name().toLowerCase(java.util.Locale.ROOT))), true);
            }
            return true;
        }

        // ---- 工作页：取走学者书稿（v0.11）----
        // 必须在 BTN_PROFESSION_BASE 兜底分支之前判（900 >= 700 会被当职业下标）
        if (id == BTN_TAKE_WIP) {
            ItemStack wip = this.resident.getWritingBook();
            if (!wip.isEmpty()) {
                this.resident.setWritingBook(ItemStack.EMPTY);
                if (!player.getInventory().add(wip)) {
                    player.drop(wip, false); // 背包满：掉脚底下，绝不吞书
                }
                this.resident.syncClient();
            }
            return true;
        }

        // ---- 工作页：写书/抄书模式切换（v0.10.3，仅学者）----
        if (id == BTN_TOGGLE_COPY) {
            if (this.resident.getProfession() == com.bmf.bmfstown.entity.profile.ProfessionType.SCHOLAR) {
                var mode = this.resident.getWorkMode();
                if (mode == com.bmf.bmfstown.entity.WorkMode.COPY)
                    this.resident.setWorkMode(com.bmf.bmfstown.entity.WorkMode.WRITE, null, null);
            }
            return true;
        }

        // ---- 知识页：装备已学书（v0.11）；再点当前生效的 = 取消生效
        //      （v0.10.4 用户定稿：要能回到"不掌握知识生效"的空挡状态）----
        if (id >= BTN_KNOWLEDGE_BASE && id < BTN_KNOWLEDGE_BASE + 100) {
            int index = id - BTN_KNOWLEDGE_BASE;
            var knowledge = this.resident.getKnowledge();
            java.util.List<String> sorted = knowledge.learnedSorted();
            if (index < 0 || index >= sorted.size()) {
                return true; // 列表刚变过：忽略
            }
            if (sorted.get(index).equals(knowledge.equippedBookId())) {
                knowledge.unequip(); // 再点已生效的 = 卸下
            } else {
                knowledge.equipByIndex(index);
            }
            this.resident.syncClient();
            broadcastEfficiency(true);
            return true;
        }

        if (id >= BTN_PROFESSION_BASE) {
            int index = id - BTN_PROFESSION_BASE;
            // 职业锁定（v0.10）：可选列表在数据层过滤（unlock.job.*），
            // 访问空间 = 该镇民所在城镇（无城镇 = 只有初始职业）
            var selectable = com.bmf.bmfstown.unlock.JobUnlocks.selectable(
                    level, this.resident.getIdentity().townId(),
                    this.resident.getProfession());
            if (index < 0 || index >= selectable.size()) {
                return true; // 列表刚变过，下标失效：忽略
            }
            ProfessionType type = selectable.get(index);
            if (this.resident.getProfession() == type) {
                return true; // 重复点不算错
            }
            // 双保险：客户端列表与服务端短暂不一致（同步延迟）时兜底
            if (!com.bmf.bmfstown.unlock.JobUnlocks.isUnlockedServer(
                    level, this.resident.getIdentity().townId(), type)) {
                player.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                        "msg.bmfstown.work.job_locked"), true);
                return true;
            }
            this.resident.changeProfession(type);
            // 订单跟着职业走：换职业一律作废当前订单（键格式不同职业互不兼容，
            // 且残留订单会让新职业的解析端出错——2026-11-06 崩溃修复）
            this.resident.getJobState().setOrderItem("");
            this.resident.syncClient();
            // 换成非战士职业 → 战士工作模式一并作废（岗位跟着职业走）
            if (type != ProfessionType.WARRIOR) {
                this.resident.setWorkMode(com.bmf.bmfstown.entity.WorkMode.NONE, null, null);
            }
            broadcastEfficiency(true);
            player.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                    "msg.bmfstown.work.profession_set",
                    this.resident.getName().getString(),
                    net.minecraft.network.chat.Component.translatable(type.displayName()).getString()), true);
            return true;
        }

        // 注意顺序：住宅按钮（300/400+）数字上比城镇按钮（100+）大，
        // 必须先判住宅范围，否则会被下面的城镇分支吞掉——
        // 400-100=300 远超城镇数，静默返回，玩家就看到"点了没反应"。
        if (id >= BTN_HOUSING_BASE) {
            java.util.List<com.bmf.bmfstown.town.TownZone> zones = housingZonesOf(level);
            int index = id - BTN_HOUSING_BASE;
            if (index < 0 || index >= zones.size()) {
                return true; // 列表刚变过，下标失效：忽略
            }
            com.bmf.bmfstown.town.TownZone zone = zones.get(index);
            assignHousing(player, level, zone);
            return true;
        }

        if (id == BTN_HOUSING_UNASSIGN) {
            if (this.resident.getIdentity().housingZoneId() == null) {
                return true; // 本来就没绑，别刷屏
            }
            assignHousing(player,level,null);
            return true;
        }

        if (id >= BTN_ASSIGN_BASE) {
            int index = id - BTN_ASSIGN_BASE;
            if (index >= towns.size()) {
                return true; // 列表刚变过，下标失效：忽略
            }
            if (!towns.get(index).canManage(player)) {
                player.displayClientMessage(net.minecraft.network.chat.Component.translatable("member.bmfstown.denied"), true);
                return true;
            }
            TownMembership.join(level, this.resident, towns.get(index), player);
            refreshHousingButtons(level);
            return true;
        }

        return true;
    }

    /**
     * 当前镇民所属城镇的住宅区列表（顺序必须与客户端 {@code housingRows()} 一致）。
     *
     * <p>客户端取的是 {@code Town.zones(HOUSING)} 的原顺序，这里照搬，
     * 不做任何额外排序——两边只要用同一个方法取，顺序就必然一致。
     */
    private java.util.List<com.bmf.bmfstown.town.TownZone> housingZonesOf(
            net.minecraft.server.level.ServerLevel level) {
        java.util.UUID townId = this.resident.getIdentity().townId();
        if (townId == null) {
            return java.util.List.of();
        }
        com.bmf.bmfstown.town.Town town =
                com.bmf.bmfstown.town.TownSaveData.get(level).findTown(townId.toString());
        if (town == null) {
            return java.util.List.of();
        }
        return town.zones(com.bmf.bmfstown.town.TownWandMode.HOUSING);
    }

    /**
     * 把镇民分配到某个住宅区。
     *
     * <p>校验顺序有讲究：先看"是不是本来就在这儿"（重复点不算错），
     * 再看容量。容量按"床数"算——没有床的区域住不了人，
     * 这符合"几张床睡几个人"的直觉。
     */
    private java.util.List<java.util.UUID> housingButtonIds = java.util.List.of();
    private java.util.UUID housingAtOpen;
    private void refreshHousingButtons(net.minecraft.server.level.ServerLevel level) {
        housingButtonIds=housingZonesOf(level).stream().map(com.bmf.bmfstown.town.TownZone::id).toList();
        housingAtOpen=this.resident.getIdentity().housingZoneId();
    }

    private void assignHousing(net.minecraft.world.entity.player.Player player,
                               net.minecraft.server.level.ServerLevel level,
                               com.bmf.bmfstown.town.TownZone zone) {
        var town=com.bmf.bmfstown.town.TownSaveData.get(level).findTown(this.resident.getIdentity().townId());
        if(town==null || !(player instanceof net.minecraft.server.level.ServerPlayer serverPlayer))return;
        if(!java.util.Objects.equals(housingAtOpen,this.resident.getIdentity().housingZoneId())
                || !housingButtonIds.equals(housingZonesOf(level).stream().map(com.bmf.bmfstown.town.TownZone::id).toList())){
            player.displayClientMessage(net.minecraft.network.chat.Component.translatable("housing.bmfstown.result.stale"),true);
            refreshHousingButtons(level);ModNetworking.sendHandbookSync(serverPlayer,false);return;
        }
        var view=com.bmf.bmfstown.town.TownHousing.view(level,town);
        var result=com.bmf.bmfstown.town.TownHousing.change(level,town,player.getUUID(),view.revision(),
                java.util.List.of(this.resident.getUUID()),zone==null?null:zone.id(),null);
        if(!result.code().equals("ok")){
            player.displayClientMessage(net.minecraft.network.chat.Component.translatable("housing.bmfstown.result."+result.code(),result.available()),true);
        } else if(result.changed()>0){
            com.bmf.bmfstown.network.HousingNetwork.personalChanged(level,town);
            if(zone==null)player.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                    "msg.bmfstown.housing.unassigned",this.resident.getName().getString()),true);
            else {
                var home=view.homes().stream().filter(z->z.id().equals(zone.id())).findFirst().orElseThrow();
                player.displayClientMessage(net.minecraft.network.chat.Component.translatable("msg.bmfstown.housing.assigned",
                        this.resident.getName().getString(),zone.name(),home.occupants()+1,home.beds()),true);
            }
        }
        refreshHousingButtons(level); ModNetworking.sendHandbookSync(serverPlayer,false);
    }

    // ==========================================================
    //  字段
    // ==========================================================

    /** 对应的镇民。客户端那份可能为 null（见构造说明）。 */
    @Nullable
    private final Resident resident;

    /**
     * 服务端专用的容器代理，让装备槽的读写落到实体身上。
     *
     * <p>客户端为 null —— 客户端不需要它，因为点击会发回服务端执行。
     */
    @Nullable
    private final Container equipmentContainer;

    /**
     * 状态数值的数据槽。
     *
     * <p>服务端这份实时从实体上读；客户端这份是个哑容器，
     * 原版同步包（{@code ClientboundContainerSetDataPacket}）会把
     * 变化写进来。见 {@link #layout} 里的说明。
     */
    private final ContainerData residentData;

    /**
     * 读一个状态数值。Screen 绘制状态行时<b>必须走这里</b>，
     * 不要直接读实体——客户端的实体档案只在数值变化时同步，
     * 而数据槽由 {@code broadcastChanges} 每 tick 比对推送，
     * 是面板上唯一保证实时的通道。
     */
    public int getStat(int index) {
        return this.residentData.get(index);
    }

    // ==========================================================
    //  构造
    // ==========================================================

    /**
     * 服务端用：拿得到实体，装备槽直接绑到实体身上。
     */
    /** 手册居民列表打开的面板：免距离关闭（用户定稿：远距离也保持打开）。 */
    private final boolean fromHandbook;
    private final Player viewer;
    private String lastWorkReason;
    private EfficiencyPayload lastEfficiency;
    private EfficiencyPayload precedingEfficiency;
    private final com.bmf.bmfstown.entity.profile.EfficiencyRefresh efficiencyRefresh =
            new com.bmf.bmfstown.entity.profile.EfficiencyRefresh();
    public EfficiencyPayload efficiencySnapshot(ProfessionType visibleProfession) {
        String id = visibleProfession.getSerializedName();
        if (lastEfficiency != null && lastEfficiency.profession().equals(id)) {
            precedingEfficiency = null;
            return lastEfficiency;
        }
        // The response and the entity's updated profession are separate messages.
        return precedingEfficiency != null && precedingEfficiency.profession().equals(id)
                ? precedingEfficiency : null;
    }
    public void acceptEfficiency(EfficiencyPayload snapshot) {
        precedingEfficiency = lastEfficiency;
        lastEfficiency = snapshot;
    }

    /** Only refresh the open menu displaying the affected resident. */
    public static void pushEfficiencyFor(net.minecraft.server.level.ServerPlayer player, Resident resident) {
        if (player.containerMenu instanceof ResidentMenu menu && menu.resident == resident) {
            menu.broadcastEfficiency(true);
        }
    }

    public ResidentMenu(int containerId, Inventory playerInventory, Resident resident) {
        this(containerId, playerInventory, resident, false);
    }

    public ResidentMenu(int containerId, Inventory playerInventory, Resident resident,
                        boolean fromHandbook) {
        super(ModMenus.RESIDENT.get(), containerId);
        this.viewer = playerInventory.player;
        this.fromHandbook = fromHandbook;
        this.resident = resident;
        if(resident!=null && viewer.level() instanceof net.minecraft.server.level.ServerLevel level)refreshHousingButtons(level);
        this.equipmentContainer = resident == null ? null : new EquipmentContainer(resident);
        this.residentData = viewer.level().isClientSide ? new SimpleContainerData(DATA_COUNT) : new ContainerData() {
            @Override
            public int get(int index) {
                // 每 tick 都会被 broadcastChanges 轮询，必须读"当前值"
                return switch (index) {
                    case DATA_HEALTH -> Mth.floor(resident.getHealth() * 2.0F);
                    case DATA_HUNGER -> resident.getStatus().hunger();
                    case DATA_MOOD -> resident.getMood();
                    case DATA_WORKMODE -> resident.getWorkMode().ordinal();
                    case DATA_WEAPONPREF -> resident.getJobState().weaponPref().ordinal();
                    case DATA_ARMOR_APPEARANCE -> com.bmf.bmfstown.entity.ArmorVisibility.mask(resident) | (viewer instanceof net.minecraft.server.level.ServerPlayer p && canSetArmorAppearance(p) ? 16 : 0);
                    default -> 0;
                };
            }

            @Override
            public void set(int index, int value) {
                // 数据槽是只读视图——状态数值由服务端逻辑改，UI 不回写
            }

            @Override
            public int getCount() {
                return DATA_COUNT;
            }
        };
        this.layout(playerInventory);
    }

    /**
     * 客户端用：实体可能还没同步过来，或者已经走远了。
     *
     * <p>这里传 {@code null} 是刻意的——客户端的槽位只用来画图标，
     * 真正的内容由服务端通过槽位同步包推送过来。
     * 如果这里硬要拿实体，会在实体未加载时抛 NPE。
     */
    public ResidentMenu(int containerId, Inventory playerInventory) {
        super(ModMenus.RESIDENT.get(), containerId);
        this.viewer = playerInventory.player;
        this.fromHandbook = false;
        this.resident = null;
        this.equipmentContainer = null;
        this.residentData = new SimpleContainerData(DATA_COUNT);
        this.layout(playerInventory);
    }

    /**
     * 摆格子。服务端和客户端走同一份代码，保证索引完全一致
     * （索引不一致会导致点 A 格动了 B 格，是最经典的 GUI bug）。
     */
    private void layout(Inventory playerInventory) {
        // ---- 装备行：6 格横排 ----
        for (int i = 0; i < EQUIP_ORDER.length; i++) {
            EquipmentSlot type = EQUIP_ORDER[i];
            int x = ResidentJournalGeometry.EQUIP_X + (i % 3) * SLOT_SIZE;
            int y = ResidentJournalGeometry.EQUIP_Y + (i / 3) * SLOT_SIZE;
            this.addSlot(new EquipmentSlotSlot(this.equipmentContainer, i, x, y, type,
                    equipmentWearer(playerInventory.player)));
        }

        // ---- 镇民背包：3 行 × 9 列（ResidentBagSlot：归属页整体失活） ----
        Container bag = this.resident != null ? this.resident.getInventory() : EMPTY_BAG;
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                int index = row * 9 + col;
                this.addSlot(new ResidentBagSlot(bag, index,
                        ResidentJournalGeometry.BAG_X + col * SLOT_SIZE,
                        ResidentJournalGeometry.BAG_Y + row * SLOT_SIZE));
            }
        }

        // ---- 玩家背包：3 行 × 9 列（中间隔着状态文字区，坐标见 PLAYER_INV_Y） ----
        // PlayerInvSlot：只在资料页激活——归属/工作页整段收起背包腾出空间，
        // 槽位必须真正 isActive()==false（而不是只不画），否则能对着看不见的格子点击
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                this.addSlot(new PlayerInvSlot(playerInventory,
                        col + row * 9 + 9,
                        ResidentJournalGeometry.PLAYER_X + col * SLOT_SIZE,
                        ResidentJournalGeometry.PLAYER_Y + row * SLOT_SIZE));
            }
        }

        // ---- 玩家快捷栏：1 行 × 9 列 ----
        for (int col = 0; col < 9; col++) {
            this.addSlot(new PlayerInvSlot(playerInventory, col,
                    ResidentJournalGeometry.PLAYER_X + col * SLOT_SIZE, ResidentJournalGeometry.HOTBAR_Y));
        }

        // ---- 学者书稿槽 ×2：桥接 resident.writingBook / copyingBook
        //      （v0.11 写作 / v0.10.3 抄书——半成品书要能像装备栏一样
        //      拿起/放回/Shift 搬运）。真实槽位 = vanilla 同步/点击/tooltip
        //      全套白送；WipSlot 只在"工作页 + 学者"激活，其他页/职业
        //      隐形且点不到。必须最后 add——槽位下标常量依赖这里的顺序 ----
        this.addSlot(new WipSlot(
                new WipBridgeContainer(this.resident, false), 0, WIP_SLOT_X, WIP_SLOT_Y));
        this.addSlot(new WipSlot(
                new WipBridgeContainer(this.resident, true), 0, COPY_SLOT_X, WIP_SLOT_Y));

        // ---- 登记数据槽 ----
        // 服务端把"实时读实体"的那份登记进来；客户端把哑容器登记进来。
        // 两边 getCount() 一致（都是 DATA_COUNT），索引才不会错位。
        // broadcastChanges 会逐槽比对、变了就走
        // ClientboundContainerSetDataPacket 推给客户端，
        // 客户端 AbstractContainerMenu.setData 写回 residentData——
        // 这就是熔炉"烧炼进度实时走"用的同一套机制。
        this.addDataSlots(this.residentData);
    }

    // ==========================================================
    //  同步
    // ==========================================================

    /**
     * 服务端每 tick 调用，把槽位与数据槽的变化推给客户端。
     *
     * <h2>为什么这里要显式处理</h2>
     * 原版 {@code AbstractContainerMenu} 的同步依赖两点：
     * <ol>
     *   <li>槽位数量在一开始就登记进 {@code remoteSlots}</li>
     *   <li>{@code broadcastChanges()} 逐格比较后只发变化的那些</li>
     * </ol>
     *
     * <p>我们的镇民背包是一个普通 {@code Container}，不属于任何方块实体，
     * 所以<b>没有任何 {@code ContainerSynchronizer} 在监听它</b>。
     * 少了这个监听，"服务端吃掉了曲奇"这件事就永远传不到客户端——
     * 玩家看到的就是"背包里的曲奇一个不少、饥饿值纹丝不动"。
     *
     * <p>这里直接调 {@code super} 就够了：{@code Slot} 自身实现了
     * {@code RemoteSlot}，{@code AbstractContainerMenu.broadcastChanges}
     * 会拿 {@code slot.getItem()} 与上次发出去的值比对，变了才发。
     * <b>数据槽（生命/饥饿/心情/好感）也走同一次 super</b>：
     * {@code addDataSlots} 登记过的值会逐项和上次发送值比对，
     * 变了就走 {@code ClientboundContainerSetDataPacket}。
     * 我们不需要自己算差异。
     *
     * <p>为什么不写成空方法（只调 super 看着像没做事）：
     * 留着它是为了<b>标注这个类的同步边界</b>——
     * 如果有人把这个方法删掉并"顺手"改成 {@code return}，
     * 整个 UI 就会退化成"打开那一刻的静态快照"。
     */
    @Override
    public void broadcastChanges() {
        super.broadcastChanges();
        if (resident != null && viewer instanceof net.minecraft.server.level.ServerPlayer player
                && player.containerMenu == this && (lastWorkReason == null || player.tickCount % 10 == 0)) {
            var reason = com.bmf.bmfstown.entity.WorkReasons.get(resident);
            String json = net.minecraft.network.chat.Component.Serializer.toJson(reason, player.registryAccess());
            if (!json.equals(lastWorkReason)) {
                var update = new net.minecraft.nbt.CompoundTag();
                update.putInt("Handle", resident.getId());
                update.putInt("Container", containerId);
                update.putString("WorkReason", json);
                net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                        new com.bmf.bmfstown.network.BindingNetwork.View(update));
                lastWorkReason = json;
            }
        }
        broadcastEfficiency(false);
    }

    private void broadcastEfficiency(boolean interactive) {
        if (resident == null || !(viewer instanceof net.minecraft.server.level.ServerPlayer player)
                || player.containerMenu != this) return;
        if (!efficiencyRefresh.shouldEvaluate(resident.level().getGameTime(), interactive)) return;
        var snapshot = new EfficiencyPayload(containerId, resident.getProfession().getSerializedName(), ResidentEfficiency.describe(resident));
        if (!snapshot.equals(lastEfficiency)) {
            net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player, snapshot);
            lastEfficiency = snapshot;
        }
    }

    /**
     * 面板关闭（玩家手动关、走远 8 格 {@code stillValid} 判 false、死亡、
     * 服务端强制关闭）时由原版调用——释放镇民的交互互斥锁。
     *
     * <p>客户端侧的菜单实例 {@code resident} 为 null，天然跳过。
     */
    @Override
    public void removed(Player player) {
        super.removed(player);
        if (this.resident != null && !player.level().isClientSide) {
            this.resident.releaseInteraction(player);
        }
    }

    // ==========================================================
    //  查询
    // ==========================================================

    /** Server-bound live menu authority, independent of render distance. */
    public boolean canSetArmorAppearance(net.minecraft.server.level.ServerPlayer player) {
        if (resident == null || !canReadLedger(player, resident) || readOnlyGuest()) return false;
        var id = resident.getIdentity().townId();
        if (id == null) return false;
        var town = com.bmf.bmfstown.town.TownSaveData.get(player.serverLevel()).findTown(id);
        return town != null && town.canManage(player);
    }

    public int armorAppearanceData() { return residentData.get(DATA_ARMOR_APPEARANCE); }
    @Nullable
    public Resident getResident() {
        return this.resident;
    }

    /** 仅当前面板可按需读取履历。手册及其选人页免距离，但要重验手册可见性。 */
    public boolean canReadLedger(net.minecraft.server.level.ServerPlayer player, Resident target) {
        if (player.containerMenu != this || this.viewer != player || target == null
                || this.resident != target || player.serverLevel().getEntity(target.getId()) != target
                || !stillValid(player)) {
            return false;
        }
        if (!this.fromHandbook) {
            return true;
        }
        var townId = target.getIdentity().townId();
        if (townId == null) {
            return false;
        }
        var town = com.bmf.bmfstown.town.TownSaveData.get(player.serverLevel()).findTown(townId);
        return town != null && town.canManage(player);
    }

    /**
     * 玩家能不能继续看这个面板。
     *
     * <p>服务端每次点击都会调它。返回 false 会自动关界面并丢弃光标上的物品。
     * 这里判距离和存活——他死了或者走远了，面板就该关。
     */
    @Override
    public boolean stillValid(Player player) {
        if (this.resident == null) {
            // 客户端：交给服务端判定，本地一律放行（否则会误关）
            return true;
        }
        if (!this.resident.isAlive()) {
            return false;
        }
        // 手册打开的面板免距离限制（用户定稿）：远距离也能看，死亡才关
        if (this.fromHandbook) {
            return true;
        }
        return player.isCloseEnough(this.resident, 8.0D);
    }

    // ==========================================================
    //  快速移动（Shift + 点击）
    // ==========================================================

    private boolean readOnlyGuest() {
        return resident != null && (resident.getIdentity().isForeignVisitor()
                || resident.getArchive().foreignOrigin() != null);
    }

    // This menu directly edits equipment, bags and manuscripts; public gifting is a distinct interaction.
    private boolean readOnlyInventory(Player viewer) {
        if (readOnlyGuest()) return true;
        if (resident == null || !(viewer.level() instanceof net.minecraft.server.level.ServerLevel world)) return false;
        var id = resident.getIdentity().townId();
        if (id == null) return false;
        var town = com.bmf.bmfstown.town.TownSaveData.get(world).findTown(id);
        return town != null && !town.canManage(viewer);
    }

    /** 一律拦住访客容器交互，包括数字键、双击收集、拖拽和快速移动。 */
    @Override
    public void clicked(int slotId, int button, net.minecraft.world.inventory.ClickType type, Player player) {
        if (!readOnlyInventory(player)) super.clicked(slotId, button, type, player);
    }

    /**
     * Shift+左键点击时，把那一格的物品搬到"另一区"。
     *
     * <p>三段逻辑：
     * <ul>
     *   <li>点在【镇民装备或背包】上 → 搬进玩家背包</li>
     *   <li>点在【玩家背包】上 → 优先搬进镇民背包（食物/杂物），
     *       如果那件东西是装备，优先放进对应装备槽</li>
     * </ul>
     *
     * <p>没有移动任何物品时返回 {@link ItemStack#EMPTY}。
     */
    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        if (readOnlyInventory(player)) return ItemStack.EMPTY;
        Slot slot = this.slots.get(index);
        if (!slot.hasItem()) {
            return ItemStack.EMPTY;
        }
        ItemStack original = slot.getItem();
        ItemStack copy = original.copy();

        boolean inResidentArea = index < PLAYER_INV_START;

        if (inResidentArea || index == WIP_SLOT_INDEX || index == COPY_SLOT_INDEX) {
            // 镇民区域 / 书稿槽 → 玩家背包（从玩家背包第一格开始找位置）
            if (!this.moveItemStackTo(original, PLAYER_INV_START, WIP_SLOT_INDEX, true)) {
                return ItemStack.EMPTY;
            }
        } else {
            // 玩家背包 → 书稿（WIP）优先还回书稿槽（空槽才收——用户定稿），
            // 然后装备槽，最后镇民背包
            boolean moved = false;
            if (original.is(com.bmf.bmfstown.ModItems.WRITING_BOOK.get())) {
                // 先试写作槽、再试抄写槽（空槽才收）
                moved = this.moveItemStackTo(original, WIP_SLOT_INDEX, COPY_SLOT_INDEX + 1, false);
            }
            if (!moved) {
                EquipmentSlot preferred = preferredEquipmentSlot(original, this.equipmentWearer(player));
                for (int i = 0; i < EQUIP_ORDER.length; i++) {
                    int menuSlot = EQUIP_START + i;
                    if (EQUIP_ORDER[i] == preferred && !this.slots.get(menuSlot).hasItem()) {
                        moved = this.moveItemStackTo(original, menuSlot, menuSlot + 1, false);
                        break;
                    }
                }
            }
            if (!moved) {
                moved = this.moveItemStackTo(original, BAG_START, PLAYER_INV_START, false);
            }
            if (!moved) {
                return ItemStack.EMPTY;
            }
        }

        if (original.isEmpty()) {
            slot.setByPlayer(ItemStack.EMPTY);
        } else {
            slot.setChanged();
        }
        return copy;
    }

    private LivingEntity equipmentWearer(Player player) {
        return this.resident != null ? this.resident : player;
    }

    @Nullable
    private static EquipmentSlot preferredEquipmentSlot(ItemStack stack, LivingEntity wearer) {
        EquipmentSlot slot = wearer.getEquipmentSlotForItem(stack);
        if (slot != EquipmentSlot.MAINHAND) {
            return slot;
        }
        if (stack.canPerformAction(ItemAbilities.SHIELD_BLOCK)) {
            return EquipmentSlot.OFFHAND;
        }
        // Vanilla falls back to MAINHAND for ordinary items as well.
        if (stack.getEquipmentSlot() == EquipmentSlot.MAINHAND
                || com.bmf.bmfstown.town.ArmoryOrders.isManagedWeapon(stack)) {
            return EquipmentSlot.MAINHAND;
        }
        return null;
    }

    /**
     * 资料页 + 工作页可用的玩家槽位。
     *
     * <p>工作页显示玩家背包（拿取学者书稿等用途，v0.11），槽位坐标与
     * 资料页同一套（PLAYER_INV_Y/HOTBAR_Y 固定）；其余页把面板下半段
     * 收掉，槽位必须 {@code isActive() == false}，vanilla 在渲染、悬停、
     * tooltip、点击分发四条路径上都会检查它，"只不画"防不住隐形点击
     * （见切页注释）。
     */
    private class PlayerInvSlot extends Slot {
        PlayerInvSlot(Container container, int index, int x, int y) {
            super(container, index, x, y);
        }

        @Override
        public boolean isActive() {
            // 工作页仅学者显示背包（学者卡点书要经玩家背包转交他人——用户 11-06 定稿）；
            // 工人/炼金的选择弹层会与背包重叠，非学者一律收起
            if (CLIENT_PAGE == PAGE_INFO) {
                return true;
            }
            return CLIENT_PAGE == PAGE_WORK
                    && ResidentMenu.this.resident != null
                    && ResidentMenu.this.resident.getProfession()
                            == com.bmf.bmfstown.entity.profile.ProfessionType.SCHOLAR;
        }
    }

    /**
     * 书稿槽的桥接容器：1 格，读写直通 {@link Resident#getWritingBook()}。
     * 镇民的 WIP 书本来是独立字段（不在任何容器里），这个桥让它以
     * 原版 Container 的身份参与菜单同步/点击——写作进度逐 tick 变化时
     * broadcastChanges 自动重推，面板关了就没有同步开销。
     */
    private static class WipBridgeContainer implements Container {
        @Nullable
        private final Resident resident;
        /** true = 桥接抄写中的书（copyingBook）；false = 写作中的书。 */
        private final boolean copy;

        WipBridgeContainer(@Nullable Resident resident, boolean copy) {
            this.resident = resident;
            this.copy = copy;
        }

        /** resident 未就绪（客户端"同步中"）按空槽处理，绝不 NPE。 */
        private ItemStack wip() {
            if (this.resident == null) {
                return ItemStack.EMPTY;
            }
            return this.copy ? this.resident.getCopyingBook() : this.resident.getWritingBook();
        }

        private void store(ItemStack stack) {
            if (this.resident != null) {
                if (this.copy) {
                    this.resident.setCopyingBook(stack);
                } else {
                    this.resident.setWritingBook(stack);
                }
                this.resident.syncClient();
            }
        }

        @Override
        public int getContainerSize() {
            return 1;
        }

        @Override
        public boolean isEmpty() {
            return this.wip().isEmpty();
        }

        @Override
        public ItemStack getItem(int slot) {
            return this.wip();
        }

        @Override
        public ItemStack removeItem(int slot, int amount) {
            ItemStack wip = this.wip();
            if (wip.isEmpty()) {
                return ItemStack.EMPTY;
            }
            ItemStack take = wip.split(Math.min(amount, wip.getCount()));
            if (wip.isEmpty()) {
                this.store(ItemStack.EMPTY);
            } else {
                this.resident.syncClient();
            }
            return take;
        }

        @Override
        public ItemStack removeItemNoUpdate(int slot) {
            ItemStack wip = this.wip();
            this.store(ItemStack.EMPTY);
            return wip;
        }

        @Override
        public void setItem(int slot, ItemStack stack) {
            // 防御：原版交换路径个别分支不走 mayPlace——只收 WIP 书，
            // 其余拒收（空=清空）。写进镇民字段的东西必须是写作中的书。
            if (stack.isEmpty()) {
                this.store(ItemStack.EMPTY);
            } else if (stack.is(com.bmf.bmfstown.ModItems.WRITING_BOOK.get())) {
                this.store(stack.copy());
            }
        }

        @Override
        public void setChanged() {
            if (this.resident != null) {
                this.resident.syncClient();
            }
        }

        @Override
        public boolean stillValid(Player player) {
            return true; // 菜单开着即有效（镇民距离校验由菜单 stillValid 统一做）
        }

        @Override
        public void clearContent() {
            this.store(ItemStack.EMPTY);
        }

        @Override
        public int getMaxStackSize() {
            return 1; // 一人一次只写一本
        }

        @Override
        public boolean canPlaceItem(int slot, ItemStack stack) {
            return stack.is(com.bmf.bmfstown.ModItems.WRITING_BOOK.get());
        }
    }

    /**
     * 学者书稿槽：只在工作页 + 学者时激活；只收写作中的书（mayPlace
     * 挡住"把别的物品换进来"），空槽也只能放回 WIP 书。
     * 非静态内部类——isActive 要读菜单实例里的 resident 判职业。
     */
    private class WipSlot extends Slot {
        WipSlot(Container container, int index, int x, int y) {
            super(container, index, x, y);
        }

        @Override
        public boolean mayPlace(ItemStack stack) {
            return stack.is(com.bmf.bmfstown.ModItems.WRITING_BOOK.get());
        }

        @Override
        public boolean isActive() {
            return CLIENT_PAGE == PAGE_WORK
                    && ResidentMenu.this.resident != null
                    && ResidentMenu.this.resident.getProfession() == ProfessionType.SCHOLAR;
        }
    }

    /** 客户端占位背包，保证两边 {@code slots} 数量一致。 */
    private static final Container EMPTY_BAG = new Container() {
        @Override
        public int getContainerSize() {
            return ResidentInventory.SIZE;
        }

        @Override
        public boolean isEmpty() {
            return true;
        }

        @Override
        public ItemStack getItem(int slot) {
            return ItemStack.EMPTY;
        }

        @Override
        public ItemStack removeItem(int slot, int amount) {
            return ItemStack.EMPTY;
        }

        @Override
        public ItemStack removeItemNoUpdate(int slot) {
            return ItemStack.EMPTY;
        }

        @Override
        public void setItem(int slot, ItemStack stack) {
        }

        @Override
        public void setChanged() {
        }

        @Override
        public boolean stillValid(Player player) {
            return true;
        }

        @Override
        public void clearContent() {
        }
    };
}
