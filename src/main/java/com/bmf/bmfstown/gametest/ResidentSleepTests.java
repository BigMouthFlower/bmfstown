package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.town.HousingZones;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import com.bmf.bmfstown.town.TownWandMode;
import com.bmf.bmfstown.town.TownZone;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.BeforeBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** 在同一夜、同一实体上观察实际睡眠 AI；只有占床的原版村民是静态夹具。 */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public class ResidentSleepTests {
    private static final String BATCH = "resident_housing_night";
    private static final UUID HOUSE_MANAGER=UUID.randomUUID();
    private static final String ROOM = "fireworkstests.room13x6x11";
    private static final List<UUID> TOWNS = new ArrayList<>();
    private static long previousTime;

    @BeforeBatch(batch = BATCH)
    public static void night(ServerLevel level) {
        previousTime = level.getDayTime();
        level.setDayTime(previousTime - Math.floorMod(previousTime, 24000L) + 16000L);
    }

    @AfterBatch(batch = BATCH)
    public static void restore(ServerLevel level) {
        for (UUID id : TOWNS) TownSaveData.get(level).remove(id.toString(), null);
        TOWNS.clear();
        level.setDayTime(previousTime);
    }

    private static final String GUARD_DAY = "resident_guard_shift_day";
    private static long beforeDay;
    @BeforeBatch(batch=GUARD_DAY)
    public static void dayForNightShift(ServerLevel level) {
        beforeDay=level.getDayTime();
        level.setDayTime(Math.floorDiv(beforeDay,24000L)*24000L+4000L);
    }
    @AfterBatch(batch=GUARD_DAY)
    public static void afterNightShift(ServerLevel level) {
        for(UUID id:TOWNS) TownSaveData.get(level).remove(id.toString(),null);
        TOWNS.clear();
        level.setDayTime(beforeDay);
    }

    @GameTest(template=ROOM,batch=GUARD_DAY,timeoutTicks=600)
    public static void nightGuardFindsBedDuringDayAndRecordsMatchingPeriod(GameTestHelper h) {
        Town town=room(h); TownZone home=housing(h,town,1,8); BlockPos head=bed(h,4);
        var r=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(4,1,4));
        r.getIdentity().setTownId(town.id()); house(h,town,r,home);
        r.changeProfession(com.bmf.bmfstown.entity.profile.ProfessionType.WARRIOR);
        r.getStatus().setHunger(20); r.getInventory().setItem(0,new ItemStack(Items.BREAD,8));
        r.setWorkMode(com.bmf.bmfstown.entity.WorkMode.GUARD_POST,null,r.blockPosition());
        var saved=town.save(); var row=new net.minecraft.nbt.CompoundTag();
        row.putUUID("Id",UUID.randomUUID()); row.putString("Name","Night watch"); row.putBoolean("Night",true);
        var members=new net.minecraft.nbt.ListTag(); var member=new net.minecraft.nbt.CompoundTag();member.putUUID("Id",r.getUUID());members.add(member);
        row.put("Members",members); var rows=new net.minecraft.nbt.ListTag();rows.add(row);
        saved.getCompound("GuardSquads").put("Rows",rows);
        TownSaveData.get(h.getLevel()).remove(town.id().toString(),null);
        TownSaveData.get(h.getLevel()).add(Town.load(saved));
        r.syncClient();
        h.assertTrue(r.isNightForMe(h.getLevel()),"Daytime should be the night crew's rest interval");
        h.startSequence().thenWaitUntil(()->requireSleeping(r,head)).thenExecuteAfter(8,()->{
            int expected=com.bmf.bmfstown.entity.WarriorDuty.period(h.getLevel().getDayTime(),2000);
            h.assertTrue(r.getStatus().save().getInt("LastSleptNightK")==expected,"Daytime rest charged to wrong day");
            r.setWorkMode(com.bmf.bmfstown.entity.WorkMode.FOLLOW,UUID.randomUUID(),null);
            h.assertFalse(r.isSleeping(),"Follow mode should release the bed");
        }).thenExecuteAfter(80,()->h.assertFalse(r.isSleeping()||r.isSleepRoutineActive(),"Following must not return to bed")).thenSucceed();
    }

    private static Town room(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        for (int x = 0; x <= 12; x++) {
            for (int z = 0; z <= 10; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.SMOOTH_STONE);
                if (x == 0 || z == 0 || x == 12 || z == 10) {
                    helper.setBlock(new BlockPos(x, 1, z), Blocks.STONE);
                    helper.setBlock(new BlockPos(x, 2, z), Blocks.STONE);
                }
            }
        }
        Town town = new Town(UUID.randomUUID(), "睡眠测试", "测试员", level.dimension().location().toString(),
                helper.absolutePos(new BlockPos(1, 1, 1)), helper.absolutePos(new BlockPos(11, 3, 9)));
        town.addMember(HOUSE_MANAGER,"Householder");
        TownSaveData.get(level).add(town);
        TOWNS.add(town.id());
        return town;
    }

    private static BlockPos bed(GameTestHelper helper, int x) {
        // 不在搭建两半床的中途触发形状更新，避免另一半尚不存在时移除床。
        ServerLevel level = helper.getLevel();
        BlockPos head = helper.absolutePos(new BlockPos(x, 1, 5));
        var state = Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING, Direction.NORTH);
        level.setBlock(head.south(), state.setValue(BedBlock.PART, BedPart.FOOT), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        level.setBlock(head, state.setValue(BedBlock.PART, BedPart.HEAD), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        return head;
    }

    private static TownZone housing(GameTestHelper helper, Town town, int fromX, int toX) {
        TownZone zone = new TownZone(UUID.randomUUID(), "住宅", helper.absolutePos(new BlockPos(fromX, 1, 2)),
                helper.absolutePos(new BlockPos(toX, 3, 8)));
        town.addZone(TownWandMode.HOUSING, zone);
        return zone;
    }

    private static void house(GameTestHelper h,Town town,Resident r,TownZone zone) {
        var level=h.getLevel();com.bmf.bmfstown.town.TownResidentDirectory.observe(r);
        var result=com.bmf.bmfstown.town.TownHousing.change(level,town,HOUSE_MANAGER,
                com.bmf.bmfstown.town.TownHousing.view(level,town).revision(),List.of(r.getUUID()),zone.id(),null);
        h.assertTrue(result.changed()==1,"Server housing assignment: "+result.code());
    }

    private static Resident resident(GameTestHelper helper, Town town, TownZone zone) {
        var r = helper.spawn(ModEntities.RESIDENT.get(), new BlockPos(4, 1, 5));
        r.getIdentity().setTownId(town.id());
        house(helper,town,r,zone);
        r.getStatus().setHunger(19);
        r.getInventory().setItem(0, new ItemStack(Items.MUSHROOM_STEW, 11));
        r.syncClient();
        if (!r.isNightForMe(helper.getLevel()) || r.isNoAi()) helper.fail("需在夜间启用正常 AI");
        return r;
    }

    @GameTest(template = ROOM, batch = BATCH, timeoutTicks = 1250)
    public static void occupiedThenReassigned(GameTestHelper helper) {
        retryAfterOccupancy(helper, true);
    }

    @GameTest(template = ROOM, batch = BATCH, timeoutTicks = 1250)
    public static void occupiedThenVacated(GameTestHelper helper) {
        retryAfterOccupancy(helper, false);
    }

    private static void retryAfterOccupancy(GameTestHelper helper, boolean reassign) {
        Town town = room(helper);
        TownZone old = housing(helper, town, 1, 5);
        TownZone other = housing(helper, town, 7, 11);
        BlockPos first = bed(helper, 3);
        BlockPos second = bed(helper, 9);
        var villager = helper.spawn(EntityType.VILLAGER, new BlockPos(3, 1, 4));
        villager.setNoAi(true);
        villager.startSleeping(first);
        Resident r = resident(helper, town, old);
        BlockPos expected = reassign ? second : first;
        helper.startSequence()
                .thenWaitUntil(() -> {
                    if (!r.isSleepRoutineActive()) throw new GameTestAssertException("未开始回家或挑床");
                })
                .thenWaitUntil(() -> {
                    if (r.isSleeping()) helper.fail("不应抢占原版村民正在使用的床");
                    if (r.isSleepRoutineActive()) throw new GameTestAssertException("尚未结束首轮挑床");
                })
                .thenExecute(() -> {
                    if (!HousingZones.isBedOccupied(helper.getLevel(), first)
                            || !villager.isSleeping() || !r.isNightForMe(helper.getLevel())) {
                        helper.fail("首轮必须因夜间唯一床被占而失败");
                    }
                    if (reassign) {
                        house(helper,town,r,other);
                        r.syncClient();
                    } else {
                        villager.stopSleeping();
                    }
                })
                .thenWaitUntil(() -> requireSleeping(r, expected))
                .thenExecuteAfter(40, () -> {
                    requireSleeping(r, expected);
                    if (reassign && !villager.isSleeping()) helper.fail("原住房里的村民被唤醒");
                })
                .thenSucceed();
    }

    /** 尚未躺下时原住宅范围整体改到另一张床；ID 相同，旧目标仍真实存在。 */
    @GameTest(template = ROOM, batch = BATCH, timeoutTicks = 1150)
    public static void retargetWhileApproachingBed(GameTestHelper helper) {
        Town town = room(helper);
        TownZone zone = housing(helper, town, 1, 11);
        BlockPos first = bed(helper, 10);
        Resident r = resident(helper, town, zone);
        helper.startSequence().thenWaitUntil(() -> {
            BlockPos nav = r.getNavigation().getTargetPos();
            if (!r.isSleepRoutineActive() || nav == null || !nav.closerThan(first, 2.0)) {
                throw new GameTestAssertException("尚未锁定原床");
            }
        }).thenExecute(() -> {
            if (r.isSleeping()) helper.fail("改框应发生在抵达原床之前");
            bed(helper, 2);
            town.resizeZone(TownWandMode.HOUSING, zone.id(), zone.min(), helper.absolutePos(new BlockPos(5, 3, 8)));
        }).thenWaitUntil(() -> {
            if (r.isSleeping() && r.getSleepingPos().filter(first::equals).isPresent()) helper.fail("重框后仍躺到区域外的旧床");
            requireSleeping(r, helper.absolutePos(new BlockPos(2, 1, 5)));
        }).thenSucceed();
    }

    private static void requireSleeping(Resident r, BlockPos expected) {
        if (!r.isSleeping() || r.getSleepingPos().filter(expected::equals).isEmpty()
                || !expected.equals(r.getIdentity().homePos())) {
            throw new GameTestAssertException("未自主在指定住宅内躺下：" + expected + "，实际 " + r.getSleepingPos());
        }
    }
}
