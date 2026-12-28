package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.entity.AdditionalTraits;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import com.bmf.bmfstown.entity.profile.TraitType;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(BmfTown.MOD_ID) @PrefixGameTestTemplate(false)
public final class NewTraitTests {
    private static final String ROOM="fireworkstests.room13x6x11";
    @GameTest(template=ROOM)
    public static void congenitalPoolAndAxisArmorAreReversible(GameTestHelper h) {
        var random=RandomSource.create(331);
        for(int i=0;i<10000;i++) h.assertTrue(TraitType.random(random)!=TraitType.FRANKENSTEIN
                && TraitType.weightedRandom(random)!=TraitType.FRANKENSTEIN,"acquired trait never born");
        Resident r=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(4,1,3)); r.setNoAi(true);
        r.getTraitState().setTraitForCommand(TraitType.MAN_IN_CASE);
        r.getStatus().setAxis(PersonalityAxis.SOCIAL,72);
        r.getStatus().setAxis(PersonalityAxis.COURAGE,35);
        double base=r.getAttributeValue(Attributes.ARMOR);
        AdditionalTraits.tick(r,h.getLevel()); AdditionalTraits.tick(r,h.getLevel());
        h.assertTrue(r.getStatus().axis(r,h.getLevel(),PersonalityAxis.SOCIAL)==22,"effective social 22");
        h.assertTrue(r.getStatus().axesView()[PersonalityAxis.SOCIAL.ordinal()]==72,"base preserved");
        h.assertTrue(r.getAttributeValue(Attributes.ARMOR)==base+2,"armor +2 once");
        r.getTraitState().setTraitForCommand(TraitType.QUIXOTE);
        AdditionalTraits.tick(r,h.getLevel());
        h.assertTrue(r.getStatus().axis(r,h.getLevel(),PersonalityAxis.SOCIAL)==72,"social restored");
        h.assertTrue(r.getStatus().axis(r,h.getLevel(),PersonalityAxis.COURAGE)==85,"courage +50");
        h.assertTrue(r.getAttributeValue(Attributes.ARMOR)==base,"armor removed");
        h.succeed();
    }
    @GameTest(template=ROOM)
    public static void thunderAttackAppliesOnceToRealMeleeAndArrowSources(GameTestHelper h) {
        var level=h.getLevel();
        var r=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(3,1,3));r.setNoAi(true);
        r.getTraitState().setTraitForCommand(TraitType.FRANKENSTEIN);
        var bow=new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.BOW);
        var arrow=new net.minecraft.world.entity.projectile.Arrow(level,r,new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.ARROW),bow);
        var melee=h.spawn(net.minecraft.world.entity.EntityType.COW,new BlockPos(4,1,3));
        var ranged=h.spawn(net.minecraft.world.entity.EntityType.COW,new BlockPos(5,1,3));
        var clear=h.spawn(net.minecraft.world.entity.EntityType.COW,new BlockPos(6,1,3));
        float rain=level.rainLevel, oldRain=level.oRainLevel, thunder=level.thunderLevel, oldThunder=level.oThunderLevel;
        try {
            level.rainLevel=level.oRainLevel=level.thunderLevel=level.oThunderLevel=1;
            double base=r.getAttributeValue(Attributes.ATTACK_DAMAGE);AdditionalTraits.tick(r,level);
            h.assertTrue(base==r.getAttributeValue(Attributes.ATTACK_DAMAGE),"no second melee attribute multiplier");
            float a=melee.getHealth(),b=ranged.getHealth();
            melee.hurt(level.damageSources().mobAttack(r),2);ranged.hurt(level.damageSources().arrow(arrow,r),2);
            h.assertTrue(melee.getHealth()==a-4 && ranged.getHealth()==b-4,"actual outgoing damage twice in thunder");
            level.rainLevel=level.oRainLevel=level.thunderLevel=level.oThunderLevel=0;
            float c=clear.getHealth();clear.hurt(level.damageSources().arrow(arrow,r),2);
            h.assertTrue(clear.getHealth()==c-2,"clear-weather damage normal");
        } finally {
            level.rainLevel=rain;level.oRainLevel=oldRain;level.thunderLevel=thunder;level.oThunderLevel=oldThunder;
        }
        h.succeed();
    }
    @GameTest(template=ROOM)
    public static void thunderRevivalPrecedesActualDeathClaim(GameTestHelper h) {
        Resident r=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(4,1,3));
        r.setNoAi(true); r.getTraitState().setTraitForCommand(TraitType.FRANKENSTEIN);
        var id=r.getUUID();var level=h.getLevel();
        float rain=level.rainLevel, oldRain=level.oRainLevel, thunder=level.thunderLevel, oldThunder=level.oThunderLevel;
        try {
            level.rainLevel=level.oRainLevel=level.thunderLevel=level.oThunderLevel=1;
            // Two accepted vanilla lethal paths, same individual; no added cooldown.
            for(int i=0;i<2;i++){
                r.setHealth(0);r.die(level.damageSources().genericKill());
                h.assertTrue(r.isAlive() && r.getHealth()>0 && r.getUUID().equals(id),"actual die path revived existing person");
                h.assertTrue(((com.bmf.bmfstown.entity.DeathReceipt)r).bmfstown$deathToken()==null,"death not claimed");
            }
            level.rainLevel=level.oRainLevel=level.thunderLevel=level.oThunderLevel=0;
            r.setHealth(0);r.die(level.damageSources().genericKill());
            h.assertTrue(!r.isAlive() && ((com.bmf.bmfstown.entity.DeathReceipt)r).bmfstown$deathToken()!=null,"clear weather actual death");
        } finally {
            level.rainLevel=rain;level.oRainLevel=oldRain;level.thunderLevel=thunder;level.oThunderLevel=oldThunder;
        }
        h.succeed();
    }
}
