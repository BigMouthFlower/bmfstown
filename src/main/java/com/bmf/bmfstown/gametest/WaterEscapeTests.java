package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.entity.EntityType;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Exercises complete goal selection and normal movement, not direct "success" calls. */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class WaterEscapeTests {
    private static final String ROOM="fireworkstests.room13x6x11";
    /** Horizontal progress is independent of merely staying afloat. A stationary source
     * pool has no current, explosions, other entities or commanded movement. */
    @GameTest(template=ROOM,timeoutTicks=700)
    public static void steersInStillWaterAtASustainedPace(GameTestHelper h) {
        for(int x=0;x<=12;x++)for(int z=0;z<=10;z++) {
            h.setBlock(x,0,z,Blocks.STONE);
            boolean wall=x==0||x==12||z==0||z==10;
            for(int y=1;y<=5;y++)h.setBlock(x,y,z,wall?Blocks.GLASS:
                    y<=2?(x>=10?Blocks.STONE:Blocks.WATER):Blocks.AIR);
        }
        var r=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(2,2,5));
        r.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED).setBaseValue(0.5);
        final java.util.ArrayDeque<Double> samples=new java.util.ArrayDeque<>();
        final double[] best={0}; final long[] last={-1};
        final var bank=h.absolutePos(new BlockPos(10,3,5));
        final var trail=new java.util.ArrayDeque<String>();
        h.succeedWhen(()->{
            long tick=h.getTick();
            if(tick!=last[0]){
                last[0]=tick;
                if(tick%5==0){
                    var path=r.getNavigation().getPath();
                    trail.addLast(String.format(java.util.Locale.ROOT,"%d:%.2f,%.2f,%.2f;%s%s;%s%d",tick,r.getX()-bank.getX(),r.getY()-bank.getY(),r.getZ()-bank.getZ(),r.isInWater()?"W":"D",r.onGround()?"G":"A",r.getNavigation().isDone()?"-":"+",path==null?-1:path.getNextNodeIndex()));
                    if(trail.size()>7)trail.removeFirst();
                }
                if(r.isInWater() && r.isAlive()){
                    samples.addLast(r.getX());
                    if(samples.size()>11)samples.removeFirst();
                    if(samples.size()==11)best[0]=Math.max(best[0],samples.peekLast()-samples.peekFirst());
                } else samples.clear();
            }
            h.assertTrue(best[0]>=0.65 && r.isAlive() && r.onGround() && !r.isInWater()
                    && r.getY()>=bank.getY()-.01 && r.getBoundingBox().maxX>bank.getX()
                    && r.getBoundingBox().minX<bank.getX()+2 && r.getBlockX()>=bank.getX(),
                    "must sustain horizontal movement, stand dry with actual support and complete centre crossing; max ten-tick approach="+best[0]+"; trail="+trail);
        });
    }
    @GameTest(template=ROOM,timeoutTicks=700)
    public static void residentSwimsOutThroughActualLowBank(GameTestHelper h){
        for(int x=0;x<=12;x++)for(int z=0;z<=10;z++){
            h.setBlock(x,0,z,Blocks.STONE);
            boolean edge=x==0||x==12||z==0||z==10;
            for(int y=1;y<=5;y++)h.setBlock(x,y,z,edge?Blocks.GLASS:Blocks.AIR);
            if(!edge){
                boolean bank=x>=9;
                h.setBlock(x,1,z,bank?Blocks.STONE:Blocks.WATER);
                h.setBlock(x,2,z,bank?Blocks.STONE:Blocks.WATER);
            }
        }
        var r=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(3,2,5));
        var shore=h.absolutePos(new BlockPos(9,3,5)); var start=r.position();
        h.succeedWhen(()->{
            h.assertTrue(r.isAlive() && !r.isInWater() && r.onGround() && r.getY()>=shore.getY()-.1 && r.position().subtract(start).horizontalDistanceSqr()>25,"must traverse pool and reach dry bank");
        });
    }
    /** The compact collision body must accompany actual water travel, not just a visual flag. */
    @GameTest(template=ROOM,timeoutTicks=760)
    public static void strokesSurfaceBreatheAndResumeStanding(GameTestHelper h) {
        for (int x=0;x<=12;x++) for (int z=0;z<=10;z++) {
            h.setBlock(x,0,z,Blocks.STONE);
            boolean edge=x==0 || x==12 || z==0 || z==10;
            for (int y=1;y<=5;y++) h.setBlock(x,y,z,edge?Blocks.GLASS:
                    y<=3 ? x>=10?Blocks.STONE:Blocks.WATER : Blocks.AIR);
        }
        var r=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(2,1,5));
        // Pin a non-teleporting trait so the route exercises real swimming and
        // landfall instead of being cut short by a random 末影步 blink.
        r.getTraitState().setTraitForCommand(com.bmf.bmfstown.entity.profile.TraitType.WALRUS);
        r.setAirSupply(100);
        final double[] first={Double.NaN,0}; final boolean[] breaths={false};
        var shore=h.absolutePos(new BlockPos(10,4,5));
        h.succeedWhen(()->{
            if (r.isAlive() && r.isInWater() && r.isSwimming()
                    && r.hasPose(net.minecraft.world.entity.Pose.SWIMMING)
                    && r.getBbHeight()<0.75 && r.getEyeHeight()<0.55) {
                if (Double.isNaN(first[0])) first[0]=r.getX();
                first[1]=Math.max(first[1],r.getX()-first[0]);
                if (!r.isEyeInFluid(net.minecraft.tags.FluidTags.WATER) && r.getAirSupply()>100) breaths[0]=true;
            }
            h.assertTrue(first[1]>1.25 && breaths[0] && r.isAlive() && r.onGround() && !r.isInWater()
                    && r.hasPose(net.minecraft.world.entity.Pose.STANDING) && r.getBbHeight()>1.4
                    && r.getBlockX()>=shore.getX() && r.getY()>=shore.getY()-.04,
                    "swim, breathe, then complete supported landfall with standing body; swimX="+first[1]
                    +" air="+r.getAirSupply()+" breathed="+breaths[0]+" pose="+r.getPose()+" box="+r.getBbHeight());
        });
    }
    @GameTest(template=ROOM,timeoutTicks=115)
    public static void residentLeavesTwoLitChargesBeforeDetonation(GameTestHelper h){
        for(int x=0;x<=12;x++)for(int z=0;z<=10;z++){
            h.setBlock(x,0,z,Blocks.STONE);
            for(int y=1;y<=4;y++) h.setBlock(x,y,z,Blocks.AIR);
        }
        var r=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(5,1,5));
        var a=h.spawn(EntityType.TNT,new BlockPos(2,1,4));var b=h.spawn(EntityType.TNT,new BlockPos(3,1,7));
        a.setFuse(110);b.setFuse(110);double d=Math.min(r.distanceToSqr(a),r.distanceToSqr(b));
        h.succeedWhen(()->{
            h.assertTrue(r.isAlive() && a.isAlive() && b.isAlive() && Math.min(r.distanceToSqr(a),r.distanceToSqr(b))>d+22,"increase clearance from both while fuses still burn");
        });
    }

    private static void fencedBridge(GameTestHelper h, boolean sealed) {
        for(int x=0;x<=12;x++)for(int z=0;z<=10;z++){
            h.setBlock(x,0,z,Blocks.STONE);
            boolean edge=x==0||x==12||z==0||z==10;
            for(int y=1;y<=5;y++)h.setBlock(x,y,z,edge?Blocks.GLASS:Blocks.AIR);
        }
        for(int x=1;x<=4;x++)for(int z=1;z<=9;z++){
            boolean bank=z==1||z==9;
            for(int y=1;y<=2;y++)h.setBlock(x,y,z,bank?Blocks.STONE:Blocks.WATER);
            if(bank)h.setBlock(x,3,z,x==1||x==4?Blocks.OAK_LOG:Blocks.OAK_FENCE);
        }
        for(int x=5;x<=8;x++)for(int z=1;z<=9;z++){
            h.setBlock(x,1,z,sealed?Blocks.STONE:Blocks.WATER);
            h.setBlock(x,2,z,Blocks.OAK_PLANKS);
            if(x==5||x==8)h.setBlock(x,3,z,Blocks.OAK_FENCE);
        }
        for(int z=1;z<=9;z++){
            h.setBlock(9,1,z,Blocks.WATER);
            h.setBlock(9,2,z,Blocks.WATER);
            for(int x=10;x<=11;x++){
                h.setBlock(x,1,z,Blocks.STONE);
                h.setBlock(x,2,z,Blocks.STONE);
            }
        }
    }

    @GameTest(template=ROOM,timeoutTicks=900)
    public static void swimsUnderFencedBridgeThroughSingleCellChannelToFarBank(GameTestHelper h){
        fencedBridge(h,false);
        var r=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(2,2,5));
        var origin=h.absolutePos(new BlockPos(0,0,0));
        var shore=h.absolutePos(new BlockPos(10,3,5));
        final boolean[] under={false};
        h.succeedWhen(()->{
            if(r.isAlive()){
                var bb=r.getBoundingBox();
                int relX=r.getBlockX()-origin.getX();
                int relZ=r.getBlockZ()-origin.getZ();
                boolean beneathDeck=relX>=5 && relX<=8 && relZ>=1 && relZ<=9
                        && r.getBlockY()-origin.getY()==1
                        && bb.minX-origin.getX()>=4.98 && bb.maxX-origin.getX()<=9.02
                        && bb.minY-origin.getY()>=0.98 && bb.maxY-origin.getY()<=2.02
                        && r.isInWater()
                        && h.getLevel().getBlockState(new BlockPos(r.getBlockX(),origin.getY()+1,r.getBlockZ())).is(Blocks.WATER)
                        && h.getLevel().getBlockState(new BlockPos(r.getBlockX(),origin.getY()+2,r.getBlockZ())).is(Blocks.OAK_PLANKS);
                if(beneathDeck)under[0]=true;
            }
            int relX=r.getBlockX()-origin.getX();
            boolean onFarBank=r.isAlive() && !r.isInWater() && r.onGround()
                    && r.getY()>=shore.getY()-.05 && r.getX()-origin.getX()>=10.0
                    && relX>=10
                    && h.getLevel().getBlockState(new BlockPos(r.getBlockX(),r.getBlockY()-1,r.getBlockZ())).is(Blocks.STONE);
            h.assertTrue(under[0] && onFarBank,
                    "must actually pass under the fenced bridge at Y1 then stand on the far bank; under="+under[0]
                    +" pos="+(r.getX()-origin.getX())+","+(r.getY()-origin.getY())+","+(r.getZ()-origin.getZ())
                    +" inWater="+r.isInWater()+" onGround="+r.onGround());
        });
    }
    @GameTest(template=ROOM,timeoutTicks=160)
    public static void sealedBridgeBottomCannotBeCrossedOrFencePenetrated(GameTestHelper h){
        fencedBridge(h,true);
        var r=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(2,2,5));
        var origin=h.absolutePos(new BlockPos(0,0,0));
        final double[] furthest={Double.NEGATIVE_INFINITY};
        h.succeedWhen(()->{
            furthest[0]=Math.max(furthest[0],r.getBoundingBox().maxX-origin.getX());
            h.assertTrue(h.getTick()>=120 && r.isAlive() && furthest[0]<=5.0001,
                    "sealed deck must not be crossed; furthest X="+furthest[0]);
        });
    }

    /** Two isolated end posts leave enough room across the diagonal. */
    @GameTest(template=ROOM,timeoutTicks=320)
    public static void swimsDiagonallyBetweenPostsOntoPlanks(GameTestHelper h) {
        for(int x=2;x<=8;x++)for(int z=2;z<=8;z++){
            boolean pool=x<=4 && z<=4;
            boolean exit=x>=5 && z>=5;
            h.setBlock(x,0,z,Blocks.STONE);
            for(int y=1;y<=5;y++){
                var block=y<=2 ? (pool?Blocks.WATER:Blocks.SPRUCE_PLANKS) : Blocks.AIR;
                if(x==2||z==2||x==8||z==8||(!pool&&!exit))block=Blocks.GLASS;
                h.setBlock(x,y,z,block);
            }
        }
        for(int y=3;y<=5;y++){
            h.setBlock(4,y,5,y==3?Blocks.OAK_FENCE:Blocks.AIR);
            h.setBlock(5,y,4,y==3?Blocks.OAK_FENCE:Blocks.AIR);
        }
        var r=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(4,2,4));
        var bank=h.absolutePos(new BlockPos(5,3,5));
        h.succeedWhen(()->h.assertTrue(r.isAlive() && r.onGround() && !r.isInWater()
                && r.getY()>=bank.getY()-.01 && r.getX()>=bank.getX() && r.getZ()>=bank.getZ(),
                "swimmer must clear both posts and reach the planks; pos="+r.position()));
    }
}
