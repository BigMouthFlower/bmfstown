package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.config.Config;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** 实体、碰撞、导航均使用测试世界。真人画面的观感不由这些断言替代。 */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class WarriorEscortTests {
    private static final String ROOM = "fireworkstests.room13x6x11";

    @GameTest(template = ROOM)
    public static void wholeWatchUsesDistinctOpposingRanks(GameTestHelper h) {
        var used=new java.util.HashSet<BlockPos>();
        for(boolean night:new boolean[]{false,true})for(int i=0;i<13;i++) {
            var p=WarriorHandoverGoal.rankSlot(BlockPos.ZERO,night,i,26);
            h.assertTrue(used.add(p),"two soldiers cannot occupy one rank slot");
            h.assertTrue((p.getX()>0)==night,"incoming and outgoing ranks must face across centre");
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void shiftAllocatesReachableGroundForEveryAvailableGuard(GameTestHelper h) {
        var level=h.getLevel();
        for(int x=1;x<=11;x++)for(int z=1;z<=9;z++) {
            h.setBlock(new BlockPos(x,0,z),Blocks.STONE);
            for(int y=1;y<=3;y++)h.setBlock(new BlockPos(x,y,z),Blocks.AIR);
        }
        var town=new com.bmf.bmfstown.town.Town(java.util.UUID.randomUUID(),"fixture","guard",
                level.dimension().location().toString(), h.absolutePos(new BlockPos(0,0,0)),
                h.absolutePos(new BlockPos(12,4,10)));
        var guards=java.util.List.of(warrior(h,1,1),warrior(h,2,1),warrior(h,3,1),warrior(h,4,1));
        // Spawn runs before the first gravity tick; GroundPathNavigation refuses all paths while airborne.
        guards.forEach(r->r.setOnGround(true));
        var places=WarriorHandoverGoal.layout(level,town,guards,h.absolutePos(new BlockPos(6,1,5)));
        h.assertTrue(places.size()==4,"all four grounded guards need distinct reachable places; got "+places.size()+" "+places);
        h.assertTrue(new java.util.HashSet<>(places.values()).size()==4,"guard places overlap");
        h.succeed();
    }
    @GameTest(template = ROOM)
    public static void watchesMeetBeforeBoundaryAndNeverHoldDuty(GameTestHelper h) {
        long absent=Long.MIN_VALUE;
        for (long edge:new long[]{-12000,0,12000,24000,36000}) {
            h.assertTrue(WarriorHandoverGoal.nextBoundary(edge-401)==absent,"too early");
            h.assertTrue(WarriorHandoverGoal.nextBoundary(edge-400)==edge && WarriorHandoverGoal.nextBoundary(edge-1)==edge,"meeting window");
            h.assertTrue(WarriorHandoverGoal.nextBoundary(edge)==absent && WarriorHandoverGoal.nextBoundary(edge+4000)==absent,"no catch-up ceremony");
            h.assertTrue(WarriorDuty.onShift(true,edge)!=WarriorDuty.onShift(true,edge-1),"no extension of duty");
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void watchUsesNearestPlazaAndSavesSpeechOnce(GameTestHelper h) {
        var town=new com.bmf.bmfstown.town.Town(java.util.UUID.randomUUID(),"test","guard","minecraft:overworld",
                new BlockPos(-11,63,-11),new BlockPos(11,75,11));
        h.assertTrue(WarriorHandoverGoal.anchor(town).equals(new BlockPos(0,63,0)),"town fallback");
        var mode=com.bmf.bmfstown.town.TownWandMode.PLAZA;
        var far=new com.bmf.bmfstown.town.TownZone(java.util.UUID.randomUUID(),"far",
                new BlockPos(7,64,7),new BlockPos(9,68,9));
        var near=new com.bmf.bmfstown.town.TownZone(java.util.UUID.randomUUID(),"near",
                new BlockPos(-3,64,-3),new BlockPos(-1,68,-1));
        town.addZone(mode,far); town.addZone(mode,near);
        h.assertTrue(WarriorHandoverGoal.anchor(town).equals(new BlockPos(-2,64,-2)),"closest plaza regardless of insertion order");
        var old=town.save();
        old.getCompound("GuardSquads").remove("LastHandover");
        h.assertTrue(com.bmf.bmfstown.town.Town.load(old).squads().lastHandover()==Long.MIN_VALUE,"old save must not suppress first meeting");
        town.squads().markHandover(12000);
        h.assertTrue(com.bmf.bmfstown.town.Town.load(town.save()).squads().lastHandover()==12000,"same boundary survives reload");
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void escortHysteresisExactEdges(GameTestHelper h) {
        int start=Math.min(Config.WARRIOR_FOLLOW_START.get(),Config.WARRIOR_TELEPORT_DIST.get()-1);
        int stop=Math.min(start-1,Config.WARRIOR_FOLLOW_STOP.get());
        double middle=(stop+start)*.5;
        h.assertFalse(WarriorGoals.FollowPlayerGoal.shouldMove(false,start*start),"边界不能启动随行");
        h.assertTrue(WarriorGoals.FollowPlayerGoal.shouldMove(false,start*start+.01),"越过外界必须出发");
        h.assertFalse(WarriorGoals.FollowPlayerGoal.shouldMove(false,middle*middle),"停留者不能抖动");
        h.assertTrue(WarriorGoals.FollowPlayerGoal.shouldMove(true,middle*middle),"跟随者不能提前停下");
        h.assertFalse(WarriorGoals.FollowPlayerGoal.shouldMove(true,stop*stop),"内界必须停下");
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void shiftsPartitionDayAndSleepLedger(GameTestHelper h) {
        for (boolean night : new boolean[]{false,true}) {
            int duty=0,sleep=0,free=0;
            int start=WarriorDuty.sleepStart(night),end=WarriorDuty.sleepEnd(night);
            for (int t=0;t<24000;t++) {
                boolean work=WarriorDuty.onShift(night,t), bed=t>=start && t<end;
                if (work && bed || work==WarriorDuty.onShift(!night,t)) { h.fail("Shift overlap: "+t); return; }
                if(work) duty++; else if(bed) sleep++; else free++;
            }
            h.assertTrue(duty==12000 && sleep==8000 && free==4000,"Wrong daily budget");
            for (int day=-1;day<=3;day++) {
                long begins=24000L*day+start;
                h.assertTrue(WarriorDuty.period(begins,start)==day && WarriorDuty.period(begins+7999,end)==day-1
                        && WarriorDuty.period(begins+8000,end)==day,"Wrong settled sleep window");
            }
        }
        h.succeed();
    }

    @GameTest(template=ROOM)
    public static void warriorModesExemptFromMissedSleepWithoutFakingSleptOrRepeatingOnReload(GameTestHelper h) {
        Resident r=warrior(h,2,3);
        r.getIdentity().setTownId(java.util.UUID.randomUUID());
        r.changeProfession(com.bmf.bmfstown.entity.profile.ProfessionType.WARRIOR);
        r.setWorkMode(WorkMode.GUARD_POST,null,r.blockPosition());r.syncClient();
        var level=h.getLevel(); long now=level.getDayTime();
        int lastComplete=WarriorDuty.period(now,WarriorDuty.sleepEnd(false));
        for (var mode: new WorkMode[]{WorkMode.NONE,WorkMode.GUARD_POST,WorkMode.FOLLOW}) {
            r.setWorkMode(mode, mode==WorkMode.FOLLOW ? java.util.UUID.randomUUID() : null,
                    mode==WorkMode.GUARD_POST?r.blockPosition():null);
            var status=r.getStatus();var before=status.save();
            before.putInt("LastSleptNightK",lastComplete-1);before.putInt("SleepChargedNightK",lastComplete-1);
            before.putInt("LastSettledDay",Integer.MIN_VALUE);before.remove("EventCounters");
            status.loadFrom(before);status.tickDaily(r,level);
            var result=status.save();
            h.assertTrue(result.getCompound("EventCounters").getInt("NO_SLEEP")==0,
                    "Local warrior in "+mode+" must be exempt from missed sleep");
            h.assertTrue(result.getInt("SleepChargedNightK")==lastComplete,
                    "Local warrior in "+mode+" must advance charged cursor by shift window");
            h.assertTrue(result.getInt("LastSleptNightK")==lastComplete-1,
                    "Exempt warrior in "+mode+" must not forge a slept night");
            status.loadFrom(result);status.tickDaily(r,level);
            var reloaded=status.save();
            h.assertTrue(reloaded.getCompound("EventCounters").getInt("NO_SLEEP")==0
                    && reloaded.getInt("SleepChargedNightK")==lastComplete
                    && reloaded.getInt("LastSleptNightK")==lastComplete-1,
                    "Reload must neither charge again nor forge sleep for "+mode);
        }
        r.setWorkMode(WorkMode.NONE,null,null);
        var stale=r.getStatus().save();
        stale.putInt("LastSleptNightK",lastComplete-5);
        stale.putInt("SleepChargedNightK",lastComplete-5);
        stale.putInt("LastSettledDay",Integer.MIN_VALUE);
        r.getStatus().loadFrom(stale);
        r.changeProfession(com.bmf.bmfstown.entity.profile.ProfessionType.NONE);
        r.getStatus().tickDaily(r,level);
        h.assertTrue(r.getStatus().save().getCompound("EventCounters").getInt("NO_SLEEP")==0,
                "Leaving duty must not retroactively charge missed warrior rest");
        r.getStatus().loadFrom(stale);
        r.getStatus().tickDaily(r,level);
        h.assertTrue(r.getStatus().save().getCompound("EventCounters").getInt("NO_SLEEP")>0,
                "Ordinary residents still incur missed sleep");
        h.succeed();
    }

    private static Resident warrior(GameTestHelper h, int x, int z) {
        Resident r=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(x,1,z));
        r.setNoAi(true);
        return r;
    }

    @GameTest(template = ROOM)
    public static void escortSafeSlotsAndOccupancy(GameTestHelper h) {
        Resident a=warrior(h,1,1), b=warrior(h,2,1);
        Player p=h.makeMockPlayer(GameType.CREATIVE);
        Vec3 center=Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(6,1,5)));
        p.setPos(center);
        h.assertTrue(WarriorGoals.FollowPlayerGoal.tryTeleport(a,p),"未找到平地");
        h.assertFalse(a.blockPosition().equals(p.blockPosition()),"不能传到玩家脚下");
        h.assertTrue(WarriorGoals.FollowPlayerGoal.tryTeleport(b,p),"没有给第二名战士预留位置");
        h.assertFalse(b.getBoundingBox().intersects(a.getBoundingBox()),"不同战士不应重叠");
        BlockPos pos=h.absolutePos(new BlockPos(3,1,3));
        h.getLevel().setBlockAndUpdate(pos.below(),Blocks.MAGMA_BLOCK.defaultBlockState());
        h.assertFalse(WarriorGoals.FollowPlayerGoal.safeSlot(a,pos),"拒绝岩浆块地面");
        h.getLevel().setBlockAndUpdate(pos.below(),Blocks.STONE.defaultBlockState());
        h.getLevel().setBlockAndUpdate(pos.above(),Blocks.STONE.defaultBlockState());
        h.assertFalse(WarriorGoals.FollowPlayerGoal.safeSlot(a,pos),"头部没有空间不能传送");
        h.getLevel().setBlockAndUpdate(pos.above(),Blocks.AIR.defaultBlockState());
        h.getLevel().setBlockAndUpdate(pos,Blocks.WATER.defaultBlockState());
        h.assertFalse(WarriorGoals.FollowPlayerGoal.safeSlot(a,pos),"拒绝有液体的落点");
        Vec3 before=a.position();
        p.setPos(center.add(0,16,0));
        h.assertFalse(WarriorGoals.FollowPlayerGoal.tryTeleport(a,p),"悬空无落点不能强传");
        h.assertTrue(before.equals(a.position()),"找不到安全点不能改变位置");
        h.succeed();
    }

    // 只替换玩家查找：GameTest 的无网络玩家不参加真实的模组登录握手。
    // Goal、寻路、距离和战斗判定调用的仍是生产实现；在线玩家查找由客户端验收。
    private static WarriorGoals.FollowPlayerGoal goal(Resident r, Player p, boolean emergency) {
        return new WarriorGoals.FollowPlayerGoal(r, emergency) {
            @Override Player leader() { return p; }
        };
    }

    /** 实际让地面导航移动多刻；石岛四周无安全近点时也不能踩上岩浆块。 */
    @GameTest(template = ROOM, timeoutTicks = 140)
    public static void escortApproachesButDoesNotWalkOntoMagma(GameTestHelper h) {
        for (int x=0; x<13; x++) for (int z=0; z<11; z++) {
            h.setBlock(new BlockPos(x,0,z), x >= 6 ? Blocks.MAGMA_BLOCK : Blocks.STONE);
            h.setBlock(new BlockPos(x,1,z), Blocks.AIR);
            h.setBlock(new BlockPos(x,2,z), Blocks.AIR);
        }
        BlockPos island=new BlockPos(10,0,5);
        h.setBlock(island,Blocks.STONE);
        Player p=h.makeMockPlayer(GameType.CREATIVE);
        p.setPos(Vec3.atBottomCenterOf(h.absolutePos(island.above())));
        Resident r=warrior(h,1,5);
        r.setNoAi(false);
        r.setWorkMode(WorkMode.FOLLOW,p.getUUID(),null);
        var escort=goal(r,p,false);
        double initial=r.distanceTo(p), health=r.getHealth();
        escort.start();
        h.onEachTick(() -> {
            escort.tick();
            h.assertFalse(h.getLevel().getBlockState(r.getOnPos()).is(Blocks.MAGMA_BLOCK),
                    "不可达玩家周围无安全落点时，跟随导航不能走上岩浆块");
            h.assertTrue(r.getHealth()>=health,"集结途中不可受岩浆伤害");
        });
        h.runAtTickTime(100, () -> {
            h.assertTrue(r.distanceTo(p)<initial-1,"拒绝危险路线后仍应向玩家附近的安全落点前进");
            h.assertTrue(r.distanceTo(p)>4 && r.isAlive(),"在岩浆块外的安全位置待命");
            h.succeed();
        });
    }

    @GameTest(template = ROOM)
    public static void escortCombatAndStableRoute(GameTestHelper h) {
        Resident r=warrior(h,1,5);
        Player p=h.makeMockPlayer(GameType.CREATIVE);
        Vec3 far=Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(11,1,5)));
        p.setPos(far);
        r.setWorkMode(WorkMode.FOLLOW,p.getUUID(),null);
        var escort=goal(r,p,false);
        var recall=goal(r,p,true);
        h.assertTrue(escort.canUse(),"未交战时应正常跟随");
        escort.start();
        // 此同步用例手动推进随行 Goal；不把手动 tick 当真人行走。
        r.setOnGround(true);
        escort.tick();
        var path=r.getNavigation().getPath();
        h.assertTrue(path != null && !path.getTarget().equals(p.blockPosition()),"必须寻路到玩家旁的站位");
        p.setYRot(p.getYRot()+150);
        p.setPos(p.position().add(0,0,.1));
        r.tickCount+=WarriorGoals.FollowPlayerGoal.REPATH_TICKS;
        escort.tick();
        h.assertTrue(path == r.getNavigation().getPath(),"小幅移动或转身不能重选路径");
        Zombie enemy=h.spawn(EntityType.ZOMBIE,new BlockPos(2,1,5));
        enemy.setNoAi(true);
        r.setTarget(enemy);
        h.assertFalse(escort.canUse(),"普通跟随不能抢近战");
        h.assertFalse(recall.canUse(),"玩家不远时不能强制脱战");
        p.setPos(r.position().add(Config.WARRIOR_TELEPORT_DIST.get()+2,12,0));
        h.assertTrue(recall.canUse(),"玩家远离战场时仍需接管归队");
        recall.start(); recall.tick();
        h.assertTrue(r.getTarget()==null,"超距归队清理滞留战斗目标");
        r.setWorkMode(WorkMode.GUARD_POST,null,r.blockPosition());
        h.assertFalse(recall.canUse() || escort.canUse(),"不影响岗哨");
        h.succeed();
    }
}
