package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.config.Speeds;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Checks physical gait transitions, measured steady-state travel and the shared path-speed API. */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public class SpeedTierTests {

    /** 源码根（GameTest 的工作目录是 run/，回到工程根再进 src）。 */
    private static final Path SOURCE_ROOT = Path.of("..", "src", "main", "java");

    /**
     * 裸速度字面量：在 moveTo / approach 调用后面直接跟一个十进制数。
     *
     * <p>允许的写法只有 {@code Speeds.normal()/hurry()/follow()} 或
     * {@code Config.XXX.get()}——两者都不含裸数字，所以扫不到。
     */
    private static final Pattern BARE_SPEED = Pattern.compile(
            "\\b(?:moveTo|approach)\\s*\\(([^;]{0,200}?)\\)\\s*;",
            Pattern.DOTALL);

    /** 在捕获组里找一个"看起来是速度"的裸数字（位于最后一个实参位置）。 */
    private static final Pattern TRAILING_NUMBER = Pattern.compile(
            "[,，]\\s*([0-9]+(?:\\.[0-9]+)?)[dD]?\\s*$");

    // ==========================================================
    //  一、三档定义本身
    // ==========================================================

    private static final String LANE="fireworkstests.room13x6x11";

    @GameTest(template=LANE,timeoutTicks=80)
    public static void actualFlatWalkAndSprint(GameTestHelper h) {
        for(int x=0;x<13;x++) for(int z=2;z<=7;z++){
            h.setBlock(x,0,z,net.minecraft.world.level.block.Blocks.STONE);
            for(int y=1;y<4;y++)h.setBlock(x,y,z,net.minecraft.world.level.block.Blocks.AIR);
        }
        var lanes=new com.bmf.bmfstown.entity.Resident[2];
        var starts=new net.minecraft.world.phys.Vec3[2];
        for(int i=0;i<2;i++){
            var spawn=h.absolutePos(new net.minecraft.core.BlockPos(1,1,3+3*i));
            var r=h.spawn(com.bmf.bmfstown.ModEntities.RESIDENT.get(),new net.minecraft.core.BlockPos(1,1,3+3*i));
            r.removeAllGoals(g->true); r.moveTo(spawn.getX()+.5,spawn.getY(),spawn.getZ()+.5,-90F,0F);
            r.setOnGround(true);lanes[i]=r;
            var end=h.absolutePos(new net.minecraft.core.BlockPos(11,1,3+3*i));
            var path=r.getNavigation().createPath(end,0);
            h.assertTrue(path!=null && path.canReach(),"flat path missing");
            boolean ok=i==1?com.bmf.bmfstown.entity.LandGait.route(r,path):r.getNavigation().moveTo(path,Speeds.normal());
            h.assertTrue(ok,"flat path rejected");
        }
        h.runAfterDelay(12,()->{
            for(int i=0;i<2;i++) {
                h.assertTrue(lanes[i].isSprinting()==(i==1) && lanes[i].onGround(),"unexpected gait at sample start: "+i);
                starts[i]=lanes[i].position();
            }
        });
        h.runAfterDelay(28,()->{
            for(int i=0;i<2;i++){
                var r=lanes[i];
                h.assertTrue(r.isSprinting()==(i==1) && r.onGround(),"unexpected gait at sample end: "+i);
                double bps=r.position().subtract(starts[i]).horizontalDistance()*20D/16;
                double reference=i==0?4.317:5.612;
                com.mojang.logging.LogUtils.getLogger().info("[BmfTown][land-gait-measure] gait={} ticks=16 blocksPerSecond={}",i==0?"walk":"sprint",bps);
                h.assertTrue(Math.abs(bps-reference)<.08,"flat speed "+bps+" vs "+reference);
                r.getNavigation().stop();
                h.assertTrue(!r.isSprinting(),"stopped route retained sprint");
            }
            h.succeed();
        });
    }

    private static net.minecraft.world.level.pathfinder.Path waterRoute(GameTestHelper h, boolean terminal) {
        var a=h.absolutePos(new net.minecraft.core.BlockPos(3,2,5));
        var b=h.absolutePos(new net.minecraft.core.BlockPos(4,2,5));
        var c=h.absolutePos(new net.minecraft.core.BlockPos(5,3,5));
        var nodes=new java.util.ArrayList<net.minecraft.world.level.pathfinder.Node>();
        for(var p:terminal?java.util.List.of(a):java.util.List.of(a,b,c)){
            var n=new net.minecraft.world.level.pathfinder.Node(p.getX(),p.getY(),p.getZ());
            n.type=p.equals(c)?net.minecraft.world.level.pathfinder.PathType.WALKABLE:net.minecraft.world.level.pathfinder.PathType.WATER;
            nodes.add(n);
        }
        return new net.minecraft.world.level.pathfinder.Path(nodes,terminal?a:c,true);
    }

    private static com.bmf.bmfstown.entity.Resident waterFixture(GameTestHelper h, boolean pad) {
        var B=net.minecraft.world.level.block.Blocks.WATER;
        var stone=net.minecraft.world.level.block.Blocks.STONE;
        var air=net.minecraft.world.level.block.Blocks.AIR;
        // Two-deep pool, dry shore on its east side, no obstacles between the last
        // water waypoint and shore. Reproduce the saved world's pad over source water.
        for(int x=1;x<=9;x++)for(int z=3;z<=7;z++){
            h.setBlock(x,0,z,stone);
            for(int y=1;y<=2;y++)h.setBlock(x,y,z,x<=4?B:stone);
            h.setBlock(x,3,z,air);h.setBlock(x,4,z,air);
            h.setBlock(x,5,z,air);
        }
        if(pad)h.setBlock(3,3,5,net.minecraft.world.level.block.Blocks.LILY_PAD);
        var r=h.spawn(com.bmf.bmfstown.ModEntities.RESIDENT.get(),new net.minecraft.core.BlockPos(3,3,5));
        r.removeAllGoals(g->true);
        var at=h.absolutePos(new net.minecraft.core.BlockPos(3,3,5));
        r.moveTo(at.getX()+.5,at.getY()+.09375,at.getZ()+.5,-90F,0F);
        r.setOnGround(pad);return r;
    }

    @GameTest(template=LANE,timeoutTicks=180)
    public static void floatingSupportWaterWaypointAllowsRealShoreRoute(GameTestHelper h) {
        var r=waterFixture(h,true);
        var path=waterRoute(h,false);
        h.assertTrue(r.getNavigation().moveTo(path,Speeds.normal()),"initial route fixture rejected");
        r.getNavigation().tick();
        h.assertTrue(r.getNavigation().getPath()==path && path.getNextNodeIndex()>0,
                "horizontally reached water waypoint below pad never advances");
        boolean[] leftPad={false};
        var end=path.getTarget();
        h.onEachTick(()->{
            if(r.getBlockX()>h.absolutePos(new net.minecraft.core.BlockPos(3,3,5)).getX())leftPad[0]=true;
            if(r.onGround() && r.getY()>=end.getY()-.001 && r.getBlockX()>=end.getX()){
                h.assertTrue(leftPad[0],"route never physically left the pad");
                h.succeed();
            }
        });
    }

    @GameTest(template=LANE)
    public static void waterWaypointDoesNotFinishRealWaterTargetOrSkipUnsupportedSpace(GameTestHelper h) {
        var r=waterFixture(h,true);
        var target=waterRoute(h,true);
        h.assertTrue(r.getNavigation().moveTo(target,Speeds.normal()),"terminal water fixture rejected");
        r.getNavigation().tick();
        h.assertTrue(!target.isDone(),"standing on pad is not arrival at a real submerged target");
        r.discard();

        r=waterFixture(h,true);
        var partialNode=target.getNode(0);
        var farTarget=h.absolutePos(new net.minecraft.core.BlockPos(8,3,5));
        var partial=new net.minecraft.world.level.pathfinder.Path(java.util.List.of(partialNode),farTarget,false);
        h.assertTrue(r.getNavigation().moveTo(partial,Speeds.normal()),"partial route fixture rejected");
        r.getNavigation().tick();
        h.assertTrue(partial.isDone() && !partial.canReach() && !partial.getEndNode().asBlockPos().equals(farTarget)
                && !com.bmf.bmfstown.entity.NavOps.withinInteractionRange(r,farTarget,2),
                "stalled partial route must end without claiming the actual target");
        r.discard();

        r=waterFixture(h,false);
        // Simulate the single navigation tick after the pad has broken but
        // before ordinary collision/gravity updates the old ground flag.
        r.setOnGround(true);
        var two=waterRoute(h,false);
        h.assertTrue(r.getNavigation().moveTo(two,Speeds.normal()),"unsupported water fixture rejected");
        r.getNavigation().tick();
        h.assertTrue(two.getNextNodeIndex()==0,"cannot advance a vertically unreached waypoint in unsupported air");
        r.discard();
        h.succeed();
    }

    @GameTest(template=LANE,timeoutTicks=120)
    public static void actualPathJumpsUpFullBlock(GameTestHelper h) {
        for(int x=0;x<13;x++)for(int z=1;z<10;z++){
            h.setBlock(x,0,z,net.minecraft.world.level.block.Blocks.STONE);
            h.setBlock(x,1,z,x<6?net.minecraft.world.level.block.Blocks.AIR:net.minecraft.world.level.block.Blocks.STONE);
            for(int y=2;y<5;y++)h.setBlock(x,y,z,net.minecraft.world.level.block.Blocks.AIR);
        }
        var r=h.spawn(com.bmf.bmfstown.ModEntities.RESIDENT.get(),new net.minecraft.core.BlockPos(2,1,5));
        // Pin a non-teleporting trait so the test measures ordinary path jumps;
        // a freshly spawned resident may otherwise roll 末影步 and skip the walk.
        r.getTraitState().setTraitForCommand(com.bmf.bmfstown.entity.profile.TraitType.WALRUS);
        r.removeAllGoals(g->true);
        var start=h.absolutePos(new net.minecraft.core.BlockPos(2,1,5));
        var end=h.absolutePos(new net.minecraft.core.BlockPos(10,2,5));
        r.moveTo(start.getX()+.5,start.getY(),start.getZ()+.5,-90F,0F);r.setOnGround(true);
        boolean ok=r.getNavigation().moveTo(end.getX()+.5,end.getY(),end.getZ()+.5,Speeds.normal());
        h.assertTrue(ok,"raised path rejected");
        boolean[] airborne={false};float initial=r.getStatus().nutrition().getExhaustionLevel();
        h.onEachTick(()->{
            if(!r.onGround() && r.getY()>start.getY()+.15)airborne[0]=true;
            if(r.onGround() && r.getX()>end.getX()-.8 && r.getY()>start.getY()+.99){
                h.assertTrue(airborne[0] && r.getStatus().nutrition().getExhaustionLevel()>=initial+.049F,
                    "full-block walking path must take off and pay ordinary jump cost");
                h.succeed();
            }
        });
    }

    /** Controlled real travel: measure the resident's actual displacement after pushing it.
     * The paid portion is spontaneous travel, never the direction or magnitude of the shove. */
    @GameTest(template=LANE)
    public static void externalForceIsNotChargedAsSprintDistance(GameTestHelper h){
        float[] food=new float[6];double[] dx=new double[6];
        for(int i=0;i<6;i++){
            for(int x=2;x<=7;x++){
                h.setBlock(x,0,5,net.minecraft.world.level.block.Blocks.STONE);
                h.setBlock(x,1,5,net.minecraft.world.level.block.Blocks.AIR);
                h.setBlock(x,2,5,net.minecraft.world.level.block.Blocks.AIR);
            }
            var r=h.spawn(com.bmf.bmfstown.ModEntities.RESIDENT.get(),new net.minecraft.core.BlockPos(3,1,5));
            var at=h.absolutePos(new net.minecraft.core.BlockPos(3,1,5));
            // Use this entity's actual collision width, not an assumed player
            // width (adult residents are 0.5 wide). Leave exactly 0.01 block.
            double startX=i==4 ? at.getX()+1-r.getBbWidth()/2D-.01D : at.getX()+.5;
            r.moveTo(startX,at.getY(),at.getZ()+.5,-90F,0F);
            r.setOnGround(true);r.setSprinting(true); r.setSpeed(.13F);
            r.setDeltaMovement(0,-.08,0);
            if(i==4)for(int y=1;y<=2;y++)h.setBlock(4,y,5,net.minecraft.world.level.block.Blocks.STONE);
            if(i==5)r.knockback(.35,-1,0);
            else if(i!=0)r.push(i==2?-.35:.35,0,0);
            float initial=r.getStatus().nutrition().getExhaustionLevel();double px=r.getX();
            var input=(i==3 || i==5)?net.minecraft.world.phys.Vec3.ZERO:new net.minecraft.world.phys.Vec3(0,0,.98);
            r.travel(input);
            dx[i]=r.getX()-px;food[i]=r.getStatus().nutrition().getExhaustionLevel()-initial;
            if(i==4){
                h.assertTrue(Math.abs(dx[i]-.01)<.002 && food[i]==0,
                        "clipped push must move only AABB clearance and pay zero: dx="+dx[i]+" food="+food[i]);
                // Same resident after the collision and removal of the wall.
                // The absorbed push must no longer suppress its genuine stride.
                for(int y=1;y<=2;y++)h.setBlock(4,y,5,net.minecraft.world.level.block.Blocks.AIR);
                double nextX=r.getX();
                r.travel(input);
                double paid=r.getStatus().nutrition().getExhaustionLevel()-initial;
                double expected=.001*Math.round(Math.abs(r.getX()-nextX)*100D);
                h.assertTrue(expected>.01 && Math.abs(paid-expected)<.00001,
                        "absorbed wall impulse suppressed subsequent stride: paid="+paid+" expected="+expected);
            }
            r.discard();
        }
        h.assertTrue(dx[0]>.11 && food[0]>.01,"control has actual paid forward ground travel");
        h.assertTrue(dx[1]>dx[0]+.3 && Math.abs(food[1]-food[0])<.001,"same-direction push charged: "+food[1]+" vs "+food[0]);
        h.assertTrue(dx[2]<0 && food[2]==0,"opposing push displaces backwards, not an active run");
        h.assertTrue(dx[3]>.3 && food[3]==0,"passive body push charged");
        h.assertTrue(Math.abs(dx[4])<.02 && food[4]==0,"clipped push at wall fabricated a movement charge: dx="+dx[4]+" food="+food[4]);
        h.assertTrue(dx[5]>.1 && food[5]==0,"knockback moved resident but must not count as owned distance");
        h.succeed();
    }

    @GameTest(template=LANE)
    public static void groundAccelerationAndJumpUseOriginalSprint(GameTestHelper h){
        for(boolean run:new boolean[]{false,true}){
            var r=h.spawn(com.bmf.bmfstown.ModEntities.RESIDENT.get(),new net.minecraft.core.BlockPos(3,1,run?3:5));
            var end=r.blockPosition().east(5);
            var path=new net.minecraft.world.level.pathfinder.Path(java.util.List.of(
                    new net.minecraft.world.level.pathfinder.Node(end.getX(),end.getY(),end.getZ())),end,true);
            r.setOnGround(true);
            if(run)com.bmf.bmfstown.entity.LandGait.route(r,path);
            else r.getNavigation().moveTo(path,Speeds.normal());
            var c=r.getMoveControl();
            c.setWantedPosition(end.getX()+.5,end.getY(),end.getZ()+.5,Speeds.normal());c.tick();
            float nativeSpeed=(float)((double).1F*(run?1D+(double).3F:1D));
            h.assertTrue(r.getSpeed()==nativeSpeed && r.isSprinting()==run,"native ground acceleration "+r.getSpeed()+" vs "+nativeSpeed);
            r.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
            float before=r.getStatus().nutrition().getExhaustionLevel();
            r.jumpFromGround();var v=r.getDeltaMovement();
            h.assertTrue(v.y>.3 && Math.abs(v.horizontalDistance()-(run?.2:0))<.00001,"single vanilla jump impulse "+v);
            h.assertTrue(Math.abs(r.getStatus().nutrition().getExhaustionLevel()-before-(run?.2:.05))<.00001,"jump energy");
            // A movement effect belongs to the base travel attribute; no second navigation multiplier.
            r.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.MOVEMENT_SLOWDOWN,80,0));
            c.setWantedPosition(end.getX()+.5,end.getY(),end.getZ()+.5,Speeds.normal());c.tick();
            h.assertTrue(Math.abs(r.getSpeed()-nativeSpeed*.85)<.00001,"slowness must reduce either gait once");
            r.discard();
        }
        h.succeed();
    }

    @GameTest(template=LANE)
    public static void sprintHysteresisAndHunger(GameTestHelper h){
        h.assertTrue(!com.bmf.bmfstown.entity.LandGait.followSprint(false,81)
                && com.bmf.bmfstown.entity.LandGait.followSprint(true,81)
                && !com.bmf.bmfstown.entity.LandGait.followSprint(true,36)
                && com.bmf.bmfstown.entity.LandGait.followSprint(false,121),"follow hysteresis");
        var r=h.spawn(com.bmf.bmfstown.ModEntities.RESIDENT.get(),new net.minecraft.core.BlockPos(3,1,3));
        var end=r.blockPosition().east(5);
        var path=new net.minecraft.world.level.pathfinder.Path(java.util.List.of(
            new net.minecraft.world.level.pathfinder.Node(end.getX(),end.getY(),end.getZ())),end,true);
        r.setOnGround(true);
        com.bmf.bmfstown.entity.LandGait.route(r,path);
        var c=r.getMoveControl();
        for(int food:new int[]{6,7,6}){
            r.getStatus().setHunger(food);c.setWantedPosition(end.getX(),end.getY(),end.getZ(),Speeds.normal());c.tick();
            h.assertTrue(r.isSprinting()==(food>6),"sprint eligibility at hunger "+food);
        }
        r.getStatus().setHunger(20);
        r.getNavigation().moveTo(path,Speeds.follow()); // large legacy numerical value does not signal sprint
        c.setWantedPosition(end.getX(),end.getY(),end.getZ(),Speeds.follow());c.tick();
        h.assertTrue(!r.isSprinting() && !guardSpeedKeyExists(),"ordinary navigation never implies sprint");
        h.succeed();
    }

    // ==========================================================
    //  二、源码不许再出现裸速度字面量（防复发）
    // ==========================================================

    @GameTest(template = "smoketests.empty3x3x3", timeoutTicks = 200)
    public static void noBareSpeedLiterals(GameTestHelper helper) {
        if (!Files.isDirectory(SOURCE_ROOT)) {
            helper.fail("[导航速度] 源码目录不可达：" + SOURCE_ROOT.toAbsolutePath()
                    + "（工作目录应为 run/，若是别的目录请同步本用例的 SOURCE_ROOT）");
            return;
        }

        List<String> offenders = new ArrayList<>();
        try (var stream = Files.walk(SOURCE_ROOT)) {
            List<Path> files = stream
                    .filter(p -> p.toString().endsWith(".java"))
                    // 用例自己会写出速度字面量做对照，跳过
                    .filter(p -> !p.toString().contains("gametest"))
                    .toList();
            for (Path file : files) {
                scan(file, offenders);
            }
        } catch (IOException e) {
            helper.fail("[导航速度] 扫源码失败：" + e);
            return;
        }

        if (offenders.isEmpty()) {
            helper.succeed();
        } else {
            helper.fail("[导航速度] 这些寻路还在用裸速度，必须改走 Speeds："
                    + String.join(" | ", offenders));
        }
    }

    /** 站岗是否被重新加回独立键（反射查，避免编译期硬依赖一个"已删的东西"）。 */
    private static boolean guardSpeedKeyExists() {
        try {
            Config.class.getField("WARRIOR_GUARD_SPEED");
            return true;
        } catch (NoSuchFieldException e) {
            return false;
        }
    }

    /** 扫一个文件里所有 moveTo/approach 调用，挑出末尾是裸数字的。 */
    private static void scan(Path file, List<String> offenders) throws IOException {
        String src = Files.readString(file, StandardCharsets.UTF_8);
        // 去掉行注释与块注释：注释里写"改前是 0.9"是合法的，不该判红
        String code = stripComments(src);
        Matcher m = BARE_SPEED.matcher(code);
        while (m.find()) {
            String args = m.group(1);
            if (TRAILING_NUMBER.matcher(args.trim()).find()) {
                offenders.add(shortName(file) + " → " + oneLine(args));
            }
        }
    }

    /** 去掉注释（只为判定用，不改原文）。 */
    private static String stripComments(String src) {
        return src.replaceAll("(?s)/\\*.*?\\*/", " ")
                .replaceAll("//[^\n]*", " ");
    }

    /** 截断超长实参，报错信息要能一眼看懂。 */
    private static String oneLine(String args) {
        String s = args.replaceAll("\\s+", " ").trim();
        return s.length() <= 70 ? s : s.substring(0, 67) + "...";
    }

    private static String shortName(Path file) {
        Path parent = file.getParent();
        return parent == null ? file.toString()
                : parent.getFileName() + "/" + file.getFileName();
    }
}