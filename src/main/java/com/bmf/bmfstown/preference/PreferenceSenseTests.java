package com.bmf.bmfstown.preference;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.entity.HomeMaterialScanManager;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import com.bmf.bmfstown.town.ScanScheduler;
import com.bmf.bmfstown.town.TownZone;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Fixtures set only the resident's base choices before observation. Actual moods and daily ledgers are never written. */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class PreferenceSenseTests {
    @GameTest(batch="resident_preference_home",template="fireworkstests.room13x6x11",timeoutTicks=100)
    public static void housingAndNearbyObserveDifferentPreferences(GameTestHelper h){
        var level=h.getLevel(); var resident=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(2,1,2));
        resident.setNoAi(true);
        try {
            resident.getStatus().ensureGenerated(resident,level);
            resident.getStatus().setAxis(PersonalityAxis.HOPE,50);
            resident.getStatus().setAxis(PersonalityAxis.COURAGE,50);
            resident.getStatus().setMood(50);
            var ids=List.of("bmfstown:color/minecraft/red","bmfstown:decoration/minecraft/carpet","bmfstown:wood/minecraft/oak",
                "bmfstown:animal/minecraft/cow",PreferenceContent.biomeMatch(level,resident.blockPosition()));
            var owner=new CompoundTag();var state=new CompoundTag();var base=new ListTag();
            for(String id:ids){var e=new CompoundTag();e.putString("Id",id);e.putBoolean("Likes",true);base.add(e);}
            state.putInt("Version",1);state.put("Base",base);owner.put("PreferenceState",state);
            resident.getPrefs().preferenceState().load(owner,false);resident.refreshPreferences(level);
            h.assertTrue(resident.getStatus().mood()==50,"base load/resolve should not award");

            var p=new BlockPos(3,2,3);h.setBlock(p.below(),Blocks.OAK_PLANKS);h.setBlock(p,Blocks.RED_CARPET);
            var zone=new TownZone(UUID.randomUUID(),"test",h.absolutePos(p.below()),h.absolutePos(p));
            // Independent of other GameTests advancing time or invalidating tags. Never assume a scan is serviced in N ticks.
            h.succeedWhen(()->{
                    HomeMaterialScanManager.request(level,zone,resident,resident.getStatus());
                    ScanScheduler.tick(level);
                    int home=resident.getStatus().mood();
                    h.assertTrue(home==59,"waiting for actual home scan; oak, red and carpet each +3: "+home);
                    try{
                    var cow=h.spawn(EntityType.COW,new BlockPos(3,1,2));
                    try {
                        cow.setNoAi(true);
                        PreferenceSenses.nearby(resident,level);int first=resident.getStatus().mood();
                        PreferenceSenses.nearby(resident,level);int twice=resident.getStatus().mood();
                        h.assertTrue(first==60&&twice==60,"passing a cow grants nothing; biome+1 only: "+first+" / "+twice);
                        BmfTown.LOGGER.info("[PreferenceSenseQA] load=50 house={} cow+biome={} repeat={}",home,first,twice);
                    } finally {cow.discard();}
                    }finally{resident.discard();}
            });
        }catch(RuntimeException | Error e){resident.discard();throw e;}
    }
}
