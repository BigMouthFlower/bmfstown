package com.bmf.bmfstown.town;

import com.bmf.bmfstown.client.TownHandbookClient;
import com.bmf.bmfstown.network.MasonDecorationNetwork;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

import java.util.List;

/**
 * 城镇手册——右键打开的"城镇账本"。
 *
 * <h2>为什么是独立物品而不是魔杖的附加功能</h2>
 * 魔杖是"编辑工具"（选点、确认），手册是"查看工具"（列表、改名、删除）。
 * 两者的使用场景分开：玩家不拿魔杖也能随时翻手册。
 *
 * <h2>打开流程</h2>
 * 右键 → 客户端立刻开屏幕（本地响应零延迟）→ 屏幕初始化时发
 * {@code HandbookRequestPayload} 拉数据 → 服务端回
 * {@code HandbookSyncPayload} → 屏幕刷新列表。
 * 首次打开会有一瞬"加载中"，之后客户端缓存了数据就几乎即时。
 */
public class TownHandbookItem extends Item {

    public TownHandbookItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        // 选区会话进行中：手册是选区工具，右键选点而非打开屏幕（双端都拦，
        // 客户端拦"本地开屏预测"，服务端拦"发同步"——事件层已经把
        // 指向方块的右键吃掉了，这里兜的是指向空气/实体的右键）
        // 装饰委托只认空手，不占用手册；客户端读取同步镜像而非集成服务器的会话表。
        if (level.isClientSide
                ? TownHandbookClient.isZoneSelecting()
                    && !MasonDecorationNetwork.SELECTING.equals(TownHandbookClient.zoneSelectEditTarget())
                : ZoneSelectSessions.active(player.getUUID())
                    && !MasonDecorationNetwork.SELECTING.equals(ZoneSelectSessions.editTarget(player.getUUID()))) {
            return InteractionResultHolder.pass(player.getItemInHand(hand));
        }
        // 建筑登记会话同理（v0.17.6）：右键是"扫描这一层"。
        // v0.17.7 补潜行例外：潜行右键在会话里是"确认"，但**确认失败/想收手**时
        // 玩家得有个开手册的入口。这个例外只在没有扫描结果时放开——
        // 有结果的时候潜行右键必须留给确认（那是主操作，不能被开屏抢走）。
        if (BuildingSessions.active(player.getUUID())) {
            BuildingSessions.Session session = BuildingSessions.get(player.getUUID());
            boolean hasResult = session != null && session.hasResult();
            if (hasResult || !player.isShiftKeyDown()) {
                return InteractionResultHolder.pass(player.getItemInHand(hand));
            }
        }
        if (level.isClientSide) {
            TownHandbookClient.open();
        }
        return InteractionResultHolder.success(player.getItemInHand(hand));
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context,
                                List<net.minecraft.network.chat.Component> tooltip,
                                TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        tooltip.add(net.minecraft.network.chat.Component.translatable(
                "tip.bmfstown.handbook.open"));
    }
}
