package com.bmf.bmfstown.preference;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.profile.BlockMaterial;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.leisure.PreferenceActivities;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Exercise the server's actually bound block/entity/biome tags, not name heuristics or fixtures. */
@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class PreferenceContentTests {
    private static final String ROOM="fireworkstests.room13x6x11";
    private static String id(String group,String path){
        return PreferenceContent.id(group,ResourceLocation.withDefaultNamespace(path));
    }
    private static boolean has(ServerLevel level,Block b,String group,String path){
        return PreferenceContent.blockMatches(level,b.defaultBlockState()).contains(id(group,path));
    }
    @GameTest(template=ROOM)
    public static void actualBlockTagsAndPottedSpecies(GameTestHelper h){
        var l=h.getLevel(); var p=PreferenceContent.candidates(l);
        h.assertTrue(p.get("color").size()>=16,"expected at least vanilla 16 dyed block colors");
        h.assertTrue(has(l,Blocks.RED_CARPET,"color","red") && has(l,Blocks.RED_CARPET,"decoration","carpet"),"red carpet must independently match both");
        h.assertTrue(!has(l,Blocks.REDSTONE_BLOCK,"color","red"),"redstone is not a dyed block");
        h.assertTrue(has(l,Blocks.OAK_TRAPDOOR,"wood","oak") && !has(l,Blocks.OAK_LEAVES,"wood","oak"),"oak family excludes living canopy");
        h.assertTrue(has(l,Blocks.POLISHED_ANDESITE_STAIRS,"stone","andesite"),"polished stone derivatives");
        h.assertTrue(has(l,Blocks.WAXED_OXIDIZED_CUT_COPPER_STAIRS,"building","copper") && !has(l,Blocks.COPPER_ORE,"building","copper"),"waxed families; not ore");
        h.assertTrue(has(l,Blocks.BAMBOO,"plant","bamboo") && !has(l,Blocks.BAMBOO,"wood","bamboo") && has(l,Blocks.BAMBOO_MOSAIC_SLAB,"wood","bamboo"),"living bamboo vs building blocks");
        h.assertTrue(has(l,Blocks.POTTED_BLUE_ORCHID,"flower","blue_orchid") && has(l,Blocks.POTTED_BLUE_ORCHID,"decoration","flower_pot"),"potted species+decoration");
        h.assertTrue(has(l,Blocks.POTTED_CACTUS,"plant","cactus") && !has(l,Blocks.POTTED_CACTUS,"flower","cactus"),"cactus species not flower");
        h.assertTrue(!p.get("flower").contains(id("flower","wither_rose")) && !has(l,Blocks.POTTED_WITHER_ROSE,"flower","wither_rose") && !p.get("flower").contains(id("flower","cherry_leaves")),"hazard/canopy excluded");
        var wild=net.minecraft.core.registries.BuiltInRegistries.BLOCK.getOptional(ResourceLocation.fromNamespaceAndPath("farmersdelight","wild_rice"));
        wild.ifPresent(b->{var ids=PreferenceContent.blockMatches(l,b.defaultBlockState());h.assertTrue(ids.contains("bmfstown:plant/farmersdelight/wild_rice") && !ids.contains("bmfstown:flower/farmersdelight/wild_rice"),"wild rice is bee forage but not a flower preference");});
        var all=new HashSet<String>();p.values().forEach(all::addAll);
        for(var m:BlockMaterial.values()) h.assertTrue(all.contains(PreferenceContent.legacyMaterial(m)),"unmapped legacy material: "+m);
        h.succeed();
    }
    @GameTest(template=ROOM)
    public static void actualEntityBiomeAndActivityRegistries(GameTestHelper h){
        var l=h.getLevel();var p=PreferenceContent.candidates(l);
        h.assertTrue(PreferenceContent.entityMatches(l,EntityType.COW).contains(id("animal","cow")) && PreferenceContent.entityMatches(l,EntityType.AXOLOTL).contains(id("animal","axolotl")),"exact animal ids");
        h.assertTrue(!p.get("animal").contains(id("animal","creeper")) && PreferenceContent.entityMatches(l,EntityType.CREEPER).contains(id("hostile","creeper")),"no friendly hostile");
        h.assertTrue(PreferenceContent.entityMatches(l,EntityType.PAINTING).contains(id("decoration","painting")),"actual decoration entity");
        h.assertTrue(p.get("biome").contains(PreferenceContent.biomeMatch(l,h.absolutePos(BlockPos.ZERO))),"current biome in live registry");
        h.assertTrue(PreferenceContent.professionMatch(ProfessionType.NONE)==null,"unemployed must not be drawn");
        for(var job:ProfessionType.values())if(job.isReal())h.assertTrue(p.get("job").contains(PreferenceContent.professionMatch(job)),"missing job "+job);
        h.assertTrue(!PreferenceActivities.enabled().isEmpty(),"expected enabled leisure activities in test configuration");
        for(var key:PreferenceActivities.enabled().keySet())h.assertTrue(p.get("hobby").contains(PreferenceContent.id("hobby",key)),"missing supported activity");
        h.assertTrue(p.get("weather").equals(Set.of(PreferenceContent.own("weather","clear"),PreferenceContent.own("weather","rain"),PreferenceContent.own("weather","thunder"),PreferenceContent.own("weather","snow"))),"four local weather outcomes");
        long before=PreferenceContent.generation(l);PreferenceContent.reload(l);
        h.assertTrue(PreferenceContent.generation(l)>before && p.equals(PreferenceContent.candidates(l)),"cache rebind must retain identical definitions");
        h.succeed();
    }
}
