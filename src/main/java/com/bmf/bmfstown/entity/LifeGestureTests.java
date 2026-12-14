package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

/** 表现层夹具，不伪称自然交往或读书。业务资格另由道路和读书调用方验证。 */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class LifeGestureTests {
    private static final String ROOM = "fireworkstests.room13x6x11";
    private static final BlockPos SHELF = new BlockPos(8, 2, 5);

    private static Resident fixture(GameTestHelper helper, UUID town, int x, boolean walking) {
        Resident resident = walking ? new Resident(ModEntities.RESIDENT.get(), helper.getLevel()) {
            @Override public boolean isFreeStrolling() { return true; }
        } : new Resident(ModEntities.RESIDENT.get(), helper.getLevel());
        var pos = helper.absolutePos(new BlockPos(x, 1, 5));
        resident.setPos(pos.getX() + .5, pos.getY(), pos.getZ() + .5);
        resident.setOnGround(true);
        resident.getIdentity().setTownId(town);
        return resident;
    }

    private static void clearLane(GameTestHelper helper) {
        for (int x = 2; x <= 10; x++) {
            helper.setBlock(x, 0, 5, Blocks.STONE);
            helper.setBlock(x, 1, 5, Blocks.AIR);
            helper.setBlock(x, 2, 5, Blocks.AIR);
        }
    }

    @GameTest(template = ROOM)
    public static void nodDoesNotOwnRouteOrResponse(GameTestHelper helper) {
        clearLane(helper);
        var level = helper.getLevel();
        var town = UUID.randomUUID();
        var actor = fixture(helper, town, 3, true);
        var other = fixture(helper, town, 6, true);
        var end = helper.absolutePos(new BlockPos(9, 1, 5));
        helper.assertTrue(actor.getNavigation().moveTo(end.getX() + .5, end.getY(), end.getZ() + .5,
                com.bmf.bmfstown.config.Speeds.normal()),
                "前置：平地有可走的路径");
        var route = actor.getNavigation().getPath();
        long old = LifeGestures.tryNod(actor, other);
        helper.assertTrue(old > 0 && actor.lifeGestureAim() >>> 24 == LifeGestures.NOD
                && other.lifeGestureAim() == 0, "只动发起人，不强制回礼");
        helper.assertTrue(LifeGestures.tryNod(other, actor) == 0, "已有动作不能反向发起");
        LifeGestures.cancelNod(actor, old);
        long next = LifeGestures.tryNod(actor, other);
        LifeGestures.cancelNod(actor, old);
        LifeGestures.cancelRecall(actor, next);
        helper.assertTrue(next > old && LifeGestures.isActive(actor, next), "旧令牌和错误类型都不能清新动作");
        actor.setYHeadRot(43f);
        other.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.STICK));
        LifeGestures.tick(actor, level);
        helper.assertTrue(actor.lifeGestureAim() == 0 && actor.lifeGestureUntil() == 0
                && actor.getNavigation().getPath() == route && actor.getYHeadRot() == 43f,
                "对方持料：中断动作，不截断路径，不恢复旧朝向");
        helper.succeed();
    }

    @GameTest(template = ROOM)
    public static void recallYieldsToActualWorkAndLosesInvalidTarget(GameTestHelper helper) {
        clearLane(helper);
        helper.setBlock(SHELF, Blocks.CHISELED_BOOKSHELF);
        var shelf = helper.absolutePos(SHELF);
        var reader = fixture(helper, UUID.randomUUID(), 5, false);
        reader.setWorkMode(WorkMode.WRITE, null, null);
        long token = LifeGestures.tryRecall(reader, shelf);
        helper.assertTrue(token > 0 && reader.lifeGestureUntil() == helper.getLevel().getGameTime() + 12
                && reader.lifeGestureAim() >>> 24 == LifeGestures.RECALL, "学者非工作时段可在取书前回望");
        reader.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BOOK));
        LifeGestures.tick(reader, helper.getLevel());
        helper.assertTrue(!LifeGestures.isActive(reader, token) && reader.lifeGestureAim() == 0
                && reader.getMainHandItem().is(Items.BOOK), "持书优先，手中物品未改");
        reader.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        helper.assertTrue(LifeGestures.tryRecall(reader, shelf) > 0, "清手后可重新申请");
        helper.setBlock(SHELF, Blocks.STONE);
        LifeGestures.tick(reader, helper.getLevel());
        helper.assertTrue(reader.lifeGestureUntil() == 0 && LifeGestures.tryRecall(reader, shelf) == 0, "换成墙后无回望");
        helper.succeed();
    }

    @GameTest(template = ROOM)
    public static void observationCancelsOnHurtAndDoesNotSurviveReload(GameTestHelper helper) {
        clearLane(helper);
        helper.setBlock(SHELF, Blocks.STONE);
        var feature = helper.absolutePos(SHELF);
        var observer = fixture(helper, UUID.randomUUID(), 4, false);
        helper.setBlock(6, 2, 5, Blocks.STONE);
        helper.assertTrue(LifeGestures.tryObserve(observer, feature) == 0, "遮挡不能注视");
        helper.setBlock(6, 2, 5, Blocks.AIR);
        helper.assertTrue(LifeGestures.tryObserve(observer, feature) > 0, "观测有效");
        observer.setLifeAttentionUntil(observer.lifeGestureUntil());
        observer.hurtTime = 4;
        LifeGestures.tick(observer, helper.getLevel());
        helper.assertTrue(observer.lifeGestureAim() == 0 && observer.lifeAttentionUntil() == 0, "受伤立即让位");
        observer.hurtTime = 0;
        helper.assertTrue(LifeGestures.tryObserve(observer, feature) > 0, "恢复后可重新申请");
        observer.setLifeAttentionUntil(observer.lifeGestureUntil());
        var tag = new CompoundTag();
        observer.addAdditionalSaveData(tag);
        observer.readAdditionalSaveData(tag);
        helper.assertTrue(observer.lifeGestureAim() == 0 && observer.lifeGestureUntil() == 0
                && observer.lifeAttentionUntil() == 0 && observer.lifeGesture == null, "动作与图标不能跨读档");
        helper.succeed();
    }
}
