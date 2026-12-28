package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.entity.JobKit;
import com.bmf.bmfstown.entity.profile.TraitType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import java.util.List;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ObsessiveChecksTests {
    private static final String ROOM="fireworkstests.room13x6x11";
    private static ChestBlockEntity chest(ServerLevel l,BlockPos p){ return (ChestBlockEntity)l.getBlockEntity(p); }
    private static float step(ServerLevel l,BlockPos p){
        var c=chest(l,p);
        ChestBlockEntity.lidAnimateTick(l,p,l.getBlockState(p),c);
        return c.getOpenNess(1F);
    }
    @GameTest(template=ROOM,timeoutTicks=100)
    public static void oneRealDepositMayPlayAnotherLidCycle(GameTestHelper h) {
        var l=h.getLevel();
        for(int x=0;x<9;x++)for(int z=0;z<9;z++) {
            h.setBlock(x,0,z,Blocks.STONE);h.setBlock(x,1,z,Blocks.AIR);h.setBlock(x,2,z,Blocks.AIR);
        }
        BlockPos p=h.absolutePos(new BlockPos(4,1,4));h.setBlock(4,1,4,Blocks.CHEST);
        var r=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(3,1,4));
        r.getTraitState().setTraitForCommand(TraitType.OBSESSIVE);
        r.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0);
        r.getInventory().addItem(new ItemStack(Items.IRON_INGOT,3));
        long seed=0;while(RandomSource.create(seed).nextFloat()>=0.35F)seed++;
        r.getRandom().setSeed(seed);
        h.assertTrue(JobKit.giveBack(l,r,List.of(p),s->s.is(Items.IRON_INGOT)),"real return must deposit the three ingots");
        boolean[] closing={false}, reopened={false}; float[] before={0F};
        h.succeedWhen(()->{
            float openness=step(l,p);
            if(openness<before[0])closing[0]=true;
            if(closing[0] && openness>before[0])reopened[0]=true;
            before[0]=openness;
            h.assertTrue(reopened[0] && h.getTick()>65 && openness==0F,"normal close, new visual open, and final close");
            h.assertTrue(chest(l,p).countItem(Items.IRON_INGOT)==3 && r.getInventory().countItem(Items.IRON_INGOT)==0
                    && ChestBlockEntity.getOpenCount(l,p)==0,"additional animations neither move goods nor open a player menu");
        });
    }

    @GameTest(template=ROOM,timeoutTicks=40)
    public static void bothChestHalvesRespectPlayerAndOtherResident(GameTestHelper h) {
        ServerLevel l=h.getLevel();BlockPos a=h.absolutePos(new BlockPos(4,1,4)),b=a.east();
        var state=Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING,Direction.NORTH);
        l.setBlock(a,state.setValue(ChestBlock.TYPE,ChestType.LEFT),2);
        l.setBlock(b,state.setValue(ChestBlock.TYPE,ChestType.RIGHT),2);
        var r=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(3,1,4));
        var s=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(6,1,4));
        r.setNoAi(true);s.setNoAi(true);
        r.containerFx(l,a,true);s.containerFx(l,b,true);
        h.runAtTickTime(2,()->{r.containerFx(l,a,false);});
        var player=h.makeMockPlayer(GameType.SURVIVAL);
        h.runAtTickTime(4,()->{
            h.assertTrue(step(l,a)>0F && step(l,b)>0F,"second resident still holds both halves open");
            chest(l,a).startOpen(player);chest(l,b).startOpen(player);s.containerFx(l,b,false);
        });
        h.runAtTickTime(6,()->{
            float oa=step(l,a),ob=step(l,b);
            h.assertTrue(oa>0.1F && ob>0.1F && ChestBlockEntity.getOpenCount(l,a)==1 && ChestBlockEntity.getOpenCount(l,b)==1,
                    "animated close preserves an actual player's two openers");
            chest(l,a).stopOpen(player);chest(l,b).stopOpen(player);
            r.containerFxOpenThenClose(l,a,15);
            l.setBlock(a,Blocks.AIR.defaultBlockState(),3);
            l.setBlock(a,Blocks.CHEST.defaultBlockState(),3);
            chest(l,a).setItem(0,new ItemStack(Items.COPPER_INGOT,2));
        });
        h.runAtTickTime(23,()->{
            h.assertTrue(chest(l,a).countItem(Items.COPPER_INGOT)==2 && ChestBlockEntity.getOpenCount(l,a)==0,
                    "late old lid release does not affect a replacement inventory");
            h.succeed();
        });
    }
}