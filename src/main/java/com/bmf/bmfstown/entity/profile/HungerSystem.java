package com.bmf.bmfstown.entity.profile;

import com.bmf.bmfstown.preference.food.FoodPreferenceIndex;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.Status;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.ItemStack;

/**
 * 饥饿推进逻辑。
 *
 * <h2>规则（全部由用户定义）</h2>
 * <ol>
 *   <li><b>消耗</b>：按真实时间，每 3 分钟掉 3 点（= 每分钟 1 点）。</li>
 *   <li><b>补充</b>：与玩家吃下去完全一致，用食物的 {@code nutrition}。</li>
 *   <li>在营养合适的食物中优先喜好，再优先较小营养值；不合适时回退普通食物。</li>
 *   <li><b>何时吃</b>：只有当他"吃下去不会溢出"时才吃。
 *       即 {@code hunger + nutrition <= MAX_HUNGER}。</li>
 *   <li><b>吃不下时</b>：什么都不做，继续饿着。</li>
 * </ol>
 *
 * <h2>为什么触发条件不设阈值</h2>
 * 用户的原话是"饥饿掉到能吃低营养了且吃了不浪费就吃"。
 * 这意味着<b>没有"低于 80% 才吃"这种阈值</b>——触发条件就是
 * "缺口 ≥ 最低营养值"。饥饿 20 时缺口 0，什么都不吃；
 * 饥饿 18 时缺口 2，可以吃曲奇(2)。
 *
 * <h2>为什么"最低营养优先"能保证不浪费</h2>
 * 因为他永远从最小的开始吃，缺口只会被最小步长填补。
 * 唯一"吃不下"的情况是背包里最小的一份都比缺口大，
 * 那时他会等——等缺口涨到够为止，而不是硬塞。
 */
public final class HungerSystem {

    /** 掉饥饿速度已配置化：{@link com.bmf.bmfstown.config.Config#HUNGER_TICKS_PER_POINT}。 */

    /**
     * 两次进食之间的最小间隔（tick）。
     *
     * <p>没有这个间隔的话，一个 {@code hunger=0} 的镇民会在同一 tick 内
     * 把背包里的 5 个胡萝卜全部吃掉（因为每吃完一个又会立刻满足条件）。
     * 20 tick = 1 秒，视觉上能看到"他一口一口吃"。
     */
    /** 进食间隔已配置化：{@link com.bmf.bmfstown.config.Config#EAT_COOLDOWN}。 */

    private HungerSystem() {
    }

    /**
     * 推进饥饿计时（六域重构后直接读写 Resident 的 Status/Growth/Identity 域）。
     *
     * @param elapsedTicks 上次检查到现在经过的 tick 数
     */
    public static void tickHunger(Resident resident, int elapsedTicks) {
        int ticksPerPoint = Config.HUNGER_TICKS_PER_POINT.get();
        if (elapsedTicks < ticksPerPoint) {
            return;
        }
        int points = elapsedTicks / ticksPerPoint;
        // 工人'效率/节能'分支的饥饿速度修正（效率饿得快 ×1.5 / 节能省粮 ×0.5）
        points = applyWorkerHungerTrait(resident, points);
        Status status = resident.getStatus();
        // 0 是下限，已经饿到底就不再往下掉
        int newHunger = Math.max(0, status.hunger() - points);
        if (newHunger != status.hunger()) {
            status.setHunger(newHunger);
            resident.syncClient();
        }
    }

    /**
     * 工人精通分支的饥饿速度修正（v0.8.1）。
     * 效率：饿得快（×1.5，力量换饭量）；节能：省粮（×0.5，慢工出细活）。
     */
    private static int applyWorkerHungerTrait(Resident resident, int points) {
        if (resident.getIdentity().profession() != ProfessionType.WORKER) {
            return points;
        }
        String choice = resident.getGrowth().perkChoice(ProfessionType.WORKER, Perks.NODE_W_ADEPT);
        if ("efficiency".equals(choice)) {
            return Math.max(1, points * 3 / 2);
        }
        if ("frugal".equals(choice)) {
            return Math.max(1, points / 2);
        }
        return points;
    }

    /**
     * 在背包里找"该吃的那个"。
     *
     * <p>规则：爱吃组优先、组内看营养，且 {@code canEatWithoutWaste} 通过。
     *
     * @return 背包槽位索引；没有能吃的就返回 {@code -1}
     */
    public static int findFoodSlot(ResidentInventory inventory, Resident resident) {
        return findFoodSlot(inventory, resident, false);
    }

    /**
     * 在背包里找"该吃的那个"（带"回血优先"放宽）。
     *
     * <p>{@code allowWaste} 为 true 时跳过"不浪费"门槛——用于
     * "血没满且饥饿够不到回血线"的场合：这时哪怕撑溢出也要吃，
     * 否则饥饿 16 拿着牛排(8)的镇民会因为"溢出"永远不开口，
     * 卡在回血线（18）下面，一点点血都回不上。
     *
     */
    public static int findFoodSlot(ResidentInventory inventory, Resident resident,
                                   boolean allowWaste) {
        int best = -1, bestNutrition = Integer.MAX_VALUE;
        boolean bestLiked = false;
        for (int i=0; i<inventory.getContainerSize(); i++) {
            ItemStack stack=inventory.getItem(i);
            if (!isMeal(stack)) continue;
            int n=stack.get(DataComponents.FOOD).nutrition();
            if (!allowWaste && !resident.getStatus().canEatWithoutWaste(n)) continue;
            boolean liked=FoodPreferenceIndex.likes(resident, stack);
            if (best<0 || (liked&&!bestLiked) || (liked==bestLiked && n<bestNutrition)) {
                best=i; bestNutrition=n; bestLiked=liked;
            }
        }
        return best;
    }

    /** A beverage with zero nutrition does not satisfy the meal request. */
    public static boolean isMeal(ItemStack stack) {
        FoodProperties f=stack.get(DataComponents.FOOD);
        return !stack.isEmpty() && f!=null && f.nutrition()>0;
    }

    /**
     * 执行一次进食。调用前应先 {@link #findFoodSlot} 确认有得吃。
     *
     * @return 进食后的饥饿值；没能吃则返回 {@code -1}
     */
    public static int eat(Resident resident, ResidentInventory inventory, int slot) {
        ItemStack stack = inventory.getItem(slot);
        if (stack.isEmpty()) {
            return -1;
        }
        FoodProperties food = stack.get(DataComponents.FOOD);
        if (food == null) {
            return -1;
        }
        int nutrition = food.nutrition();
        Status status = resident.getStatus();
        if (!status.canEatWithoutWaste(nutrition)) {
            return -1;
        }

        inventory.extractOne(slot);
        status.setHunger(status.hunger() + nutrition);
        resident.syncClient();
        return status.hunger();
    }
}
