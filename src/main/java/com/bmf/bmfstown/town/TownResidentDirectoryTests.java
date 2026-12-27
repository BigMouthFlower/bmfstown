package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.gametest.AcceptedDeathTests;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameType;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class TownResidentDirectoryTests {
    private static final String ROOM = "fireworkstests.room13x6x11";

    @GameTest(template = ROOM)
    public static void realTownRosterSurvivesUnloadAndUpdatesOnMembershipAndProfession(GameTestHelper h) {
        var level = h.getLevel();
        var a = town(h, 0);
        var b = town(h, 7);
        var data = TownResidentDirectory.get(level);
        var player = h.makeMockPlayer(GameType.SURVIVAL);
        var first = resident(h, 2, a.id(), ProfessionType.WORKER);
        var unbound = resident(h, 3, null, ProfessionType.SCHOLAR);
        var unloaded = resident(h, 4, a.id(), ProfessionType.WORKER);
        var guest = resident(h, 5, a.id(), ProfessionType.WARRIOR);
        guest.getIdentity().markForeignVisit(UUID.randomUUID(), a.id()); // 兼容加载中的旧错配镇籍也不能把来客计为本地人
        var wandering = resident(h, 6, a.id(), ProfessionType.ALCHEMIST);
        wandering.getIdentity().markWanderer(level.getGameTime());
        var other = resident(h, 8, b.id(), ProfessionType.TAVERNKEEP);
        try {
            check(h, data, a, 0, 0);
            TownResidentDirectory.observe(first);
            check(h, data, a, 0, 0); // 未入图的实体绝不被登记
            for (var r : new Resident[]{first, unbound, unloaded, guest, wandering, other}) add(h, r);
            check(h, data, a, 2, 1);
            check(h, data, b, 1, 1);

            first.changeProfession(ProfessionType.SCHOLAR);
            check(h, data, a, 2, 2);
            unloaded.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
            h.assertTrue(level.getEntity(unloaded.getUUID()) == null, "Resident is no longer in the loaded entity set");
            check(h, data, a, 2, 2);
            var saved = TownResidentDirectory.load(data.save(new CompoundTag(), level.registryAccess()), level.registryAccess());
            check(h, saved, a, 2, 2);
            check(h, saved, b, 1, 1);

            // 相同实体标识按重载实体身份覆盖，不当第三位新居民。
            var reloaded = resident(h, 4, a.id(), ProfessionType.WORKER);
            reloaded.setUUID(unloaded.getUUID());
            add(h, reloaded);
            check(h, data, a, 2, 2);
            reloaded.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);

            h.assertTrue(TownMembership.join(level, first, b, player), "Actual transfer");
            check(h, data, a, 1, 1);
            check(h, data, b, 2, 2);
            h.assertTrue(TownMembership.leave(first, player), "Actual departure");
            check(h, data, b, 1, 1);

            h.assertTrue(TownMembership.join(level, unbound, a, player), "Actual joining");
            unbound.changeProfession(ProfessionType.NONE);
            check(h, data, a, 2, 1);
            unbound.discard();
            check(h, data, a, 1, 1);
            h.assertTrue(TownMembership.disband(level, a.id()), "Disband clears even unopened resident chunks");
            check(h, data, a, 0, 0);
        } finally {
            for (var r : new Resident[]{first, unbound, unloaded, guest, wandering, other}) {
                if (!r.isRemoved()) r.discard();
            }
            TownMembership.disband(level, a.id());
            TownMembership.disband(level, b.id());
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void rosterRemovesOnlyAcceptedDeath(GameTestHelper h) {
        var level = h.getLevel();
        var town = town(h, 0);
        var r = resident(h, 3, town.id(), ProfessionType.WORKER);
        var data = TownResidentDirectory.get(level);
        try {
            add(h, r);
            check(h, data, town, 1, 1);
            var source = level.damageSources().genericKill();
            AcceptedDeathTests.cancelOnly(r, EventPriority.LOWEST, () -> r.hurt(source, Float.MAX_VALUE));
            check(h, data, town, 1, 1);
            r.die(source);
            check(h, data, town, 0, 0);
        } finally {
            r.discard();
            TownMembership.disband(level, town.id());
        }
        h.succeed();
    }

    private static Resident resident(GameTestHelper h, int x, UUID town, ProfessionType job) {
        var result = ModEntities.RESIDENT.get().create(h.getLevel());
        java.util.Objects.requireNonNull(result).moveTo(h.absolutePos(new BlockPos(x, 1, 3)).getBottomCenter());
        result.setNoAi(true);
        result.getIdentity().setTownId(town);
        result.getIdentity().setProfession(job);
        return result;
    }

    private static void add(GameTestHelper h, Resident resident) {
        h.assertTrue(h.getLevel().addFreshEntity(resident), "Real resident added");
    }

    private static Town town(GameTestHelper h, int x) {
        var level = h.getLevel();
        var town = new Town(UUID.randomUUID(), "Roster", "GameTest", level.dimension().location().toString(),
                h.absolutePos(new BlockPos(x, 0, 0)), h.absolutePos(new BlockPos(x + 4, 4, 6)));
        TownSaveData.get(level).add(town);
        return town;
    }

    private static void check(GameTestHelper h, TownResidentDirectory data, Town town, int residents, int jobs) {
        var expected = new TownResidentDirectory.Population(residents, jobs);
        h.assertTrue(data.population(town.id()).equals(expected),
                "Roster " + data.population(town.id()) + " instead of " + expected);
    }

    @GameTest(template = ROOM)
    public static void squadOrdersAreOneShotAndSurviveChunkUnload(GameTestHelper h) {
        var level=h.getLevel();
        var town=town(h,0);
        var cookie=net.minecraft.server.network.CommonListenerCookie.createInitial(
                new com.mojang.authlib.GameProfile(UUID.randomUUID(),"SquadTester"),false);
        var player=new net.minecraft.server.level.ServerPlayer(level.getServer(),level,cookie.gameProfile(),cookie.clientInformation());
        var warrior=resident(h,2,town.id(),ProfessionType.WARRIOR);
        add(h,warrior);
        var id=warrior.getUUID();
        var data=new CompoundTag(); data.putString("Name","Night watch");data.putBoolean("Night",true);
        data.putLong("SquadRevision",0);
        town.addMember(UUID.randomUUID(),"Other");
        try {
            h.assertTrue(GuardSquads.apply(player,town,"squad_create",data)!=null,"nonmember cannot manage squads");
            town.addMember(player.getUUID(),"SquadTester");
            h.assertTrue(GuardSquads.apply(player,town,"squad_create",data)==null,"member creates squad");
            h.assertTrue(GuardSquads.apply(player,town,"squad_create",data)!=null,"obsolete request cannot replay");
            var duplicate=data.copy();
            duplicate.putLong("SquadRevision",town.squads().revision());
            duplicate.putString("Name"," "+data.getString("Name").toUpperCase(java.util.Locale.ROOT)+" ");
            h.assertTrue("duplicate_name".equals(GuardSquads.apply(player,town,"squad_create",duplicate)), "duplicate squad rejected");
            duplicate.putString("Name","   ");
            h.assertTrue("bad_name".equals(GuardSquads.apply(player,town,"squad_create",duplicate)), "blank squad rejected");
            h.assertTrue(town.squads().revision()==1, "bad names leave the roster unchanged");
            var row=town.squads().save().getList("Rows",net.minecraft.nbt.Tag.TAG_COMPOUND).getCompound(0);
            var squad=row.getUUID("Id");data.putUUID("Squad",squad);
            var member=new CompoundTag();member.putUUID("Id",id);
            var members=new net.minecraft.nbt.ListTag();members.add(member);data.put("Residents",members);
            data.putLong("SquadRevision",1);h.assertTrue(GuardSquads.apply(player,town,"squad_add",data)==null,"add warrior");
            h.assertTrue(GuardSquads.night(warrior),"night is resolved from assigned squad");
            warrior.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
            var offlineRoster=new CompoundTag();
            GuardSquads.snapshot(level,town,offlineRoster);
            var card=offlineRoster.getList("Warriors",net.minecraft.nbt.Tag.TAG_COMPOUND).getCompound(0);
            h.assertTrue(card.hasUUID("Id")&&card.getUUID("Id").equals(id)&&!card.getBoolean("Loaded"),"offline warrior appears without chunk ticket");
            data.putLong("SquadRevision",2);data.putString("Mode","follow");
            h.assertTrue(GuardSquads.apply(player,town,"squad_order",data)==null,"order queued without loading chunk");
            var saved=Town.load(town.save());
            h.assertTrue(saved.squads().members(squad).contains(id)&&saved.squads().save().getList("Pending",10).size()==1,"roster and pending order survive persistence");
            warrior=resident(h,2,town.id(),ProfessionType.WARRIOR); warrior.setUUID(id);add(h,warrior);
            h.assertTrue(warrior.getWorkMode()==com.bmf.bmfstown.entity.WorkMode.FOLLOW&&player.getUUID().equals(warrior.getGuardFollowPlayerId()),"unloaded order consumed on load");
            warrior.setWorkMode(com.bmf.bmfstown.entity.WorkMode.NONE,null,null);
            TownResidentDirectory.observe(warrior);
            h.assertTrue(warrior.getWorkMode()==com.bmf.bmfstown.entity.WorkMode.NONE&&GuardSquads.night(warrior),"later personal command wins without leaving squad");
            var orders=ArmoryOrders.get(level);
            var standard=orders.saveProfile(town.id(),null,0,"Night kit",java.util.Map.of());
            var personal=orders.saveProfile(town.id(),null,0,"Personal kit",java.util.Map.of());
            town.squads().setPlan(squad,standard.id());
            orders.applyProfile(town.id(),personal.id(),java.util.Set.of(id));
            data.putLong("SquadRevision",town.squads().revision());
            h.assertTrue(GuardSquads.apply(player,town,"squad_remove",data)==null&&personal.id().equals(orders.profileOf(town.id(),id)),"leaving retains independent personal profile");
            data.putLong("SquadRevision",town.squads().revision());
            h.assertTrue(GuardSquads.apply(player,town,"squad_add",data)==null&&standard.id().equals(orders.profileOf(town.id(),id)),"joining applies squad kit");
            warrior.changeProfession(ProfessionType.WORKER);
            h.assertTrue(orders.profileOf(town.id(),id)==null,"retiring warrior detaches inherited kit");
            h.assertTrue(!town.squads().members(squad).contains(id),"career change clears squad");
        } finally {
            if(!warrior.isRemoved())warrior.discard();TownMembership.disband(level,town.id());
        }
        h.succeed();
    }

    private static TownZone housingBed(GameTestHelper h,Town town,int x) {
        var p=h.absolutePos(new BlockPos(x,1,2));
        var z=new TownZone(UUID.randomUUID(),"Home "+x,p,p);town.addZone(TownWandMode.HOUSING,z);
        var state=net.minecraft.world.level.block.Blocks.WHITE_BED.defaultBlockState().setValue(
                net.minecraft.world.level.block.BedBlock.FACING,net.minecraft.core.Direction.NORTH);
        var part=net.minecraft.world.level.block.BedBlock.PART;
        int flags=net.minecraft.world.level.block.Block.UPDATE_CLIENTS|net.minecraft.world.level.block.Block.UPDATE_KNOWN_SHAPE;
        h.getLevel().setBlock(p.south(),state.setValue(part,net.minecraft.world.level.block.state.properties.BedPart.FOOT),flags);
        h.getLevel().setBlock(p,state.setValue(part,net.minecraft.world.level.block.state.properties.BedPart.HEAD),flags);
        return z;
    }

    @GameTest(template=ROOM)
    public static void housingBatchSwapAndStaleCapacityAreAtomic(GameTestHelper h) {
        var level=h.getLevel();var town=town(h,0);var actor=UUID.randomUUID();town.addMember(actor,"Member");
        var a=housingBed(h,town,1);var b=housingBed(h,town,4);
        var r1=resident(h,1,town.id(),ProfessionType.WORKER);var r2=resident(h,2,town.id(),ProfessionType.SCHOLAR);
        var one=java.util.List.of(r1.getUUID());var two=java.util.List.of(r2.getUUID());
        try {
            add(h,r1);add(h,r2);var v=TownHousing.view(level,town);
            var shortage=TownHousing.change(level,town,actor,v.revision(),java.util.List.of(r1.getUUID(),r2.getUUID()),a.id(),null);
            h.assertTrue(shortage.code().equals("full")&&shortage.available()==1&&r1.getIdentity().housingZoneId()==null
                    &&r2.getIdentity().housingZoneId()==null,"no partial batch");
            h.assertTrue("denied".equals(TownHousing.change(level,town,UUID.randomUUID(),v.revision(),one,a.id(),null).code()),"outside member rejected");
            h.assertTrue("invalid".equals(TownHousing.change(level,town,actor,v.revision(),java.util.List.of(UUID.randomUUID()),a.id(),null).code()),"outside resident rejected");
            h.assertTrue(TownHousing.change(level,town,actor,v.revision(),one,a.id(),null).changed()==1,"first real reservation");
            h.assertTrue("stale".equals(TownHousing.change(level,town,actor,v.revision(),two,b.id(),null).code()),"concurrent stale request rejected");
            var next=TownHousing.view(level,town).revision();
            h.assertTrue(TownHousing.change(level,town,actor,next,two,b.id(),null).changed()==1,"reserve other bed");
            next=TownHousing.view(level,town).revision();
            h.assertTrue(TownHousing.change(level,town,actor,next,one,b.id(),r2.getUUID()).changed()==2
                    &&a.id().equals(r2.getIdentity().housingZoneId())&&b.id().equals(r1.getIdentity().housingZoneId()),"two full homes exchange without dropping occupants");
            h.assertTrue(TownHousing.change(level,town,actor,TownHousing.view(level,town).revision(),one,null,null).changed()==1,"explicit release");
            next=TownHousing.view(level,town).revision();level.setBlock(b.min(),net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(),2);
            h.assertTrue("stale".equals(TownHousing.change(level,town,actor,next,one,b.id(),null).code()),"same tick actual bed removal invalidates previous snapshot");
            h.assertTrue("full".equals(TownHousing.change(level,town,actor,TownHousing.view(level,town).revision(),one,b.id(),null).code()),"empty house cannot house extra residents");
        } finally { r1.discard();r2.discard();TownMembership.disband(level,town.id()); }
        h.succeed();
    }

    @GameTest(template=ROOM)
    public static void housingOfflineAuthoritativeAndUnknownAreDistinct(GameTestHelper h) {
        var level=h.getLevel();var town=town(h,0);var actor=UUID.randomUUID();town.addMember(actor,"Member");
        var a=housingBed(h,town,1);var b=housingBed(h,town,4);var alias=new TownZone(UUID.randomUUID(),"Overlap",a.min(),a.max());
        town.addZone(TownWandMode.HOUSING,alias);
        var p=a.min().offset(131072,0,131072);var remote=new TownZone(UUID.randomUUID(),"Unobserved",p,p);town.addZone(TownWandMode.HOUSING,remote);
        var r=resident(h,2,town.id(),ProfessionType.WORKER);var id=r.getUUID();var one=java.util.List.of(id);
        try {
            add(h,r);var view=TownHousing.view(level,town);
            h.assertTrue(view.homes().stream().anyMatch(z->z.id().equals(alias.id())&&z.beds()==0),"one physical bed belongs to exactly one zone");
            h.assertTrue(view.homes().stream().anyMatch(z->z.id().equals(remote.id())&&!z.verified()&&z.beds()==-1)
                    &&level.getChunkSource().getChunkNow(p.getX()>>4,p.getZ()>>4)==null,"unknown remote chunk is not empty, no forced loading");
            h.assertTrue("unknown".equals(TownHousing.change(level,town,actor,view.revision(),one,remote.id(),null).code()),"cannot manufacture an unknown vacancy");
            h.assertTrue(TownHousing.change(level,town,actor,view.revision(),one,a.id(),null).changed()==1,"house first resident");
            r.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
            h.assertTrue(level.getEntity(id)==null && HousingZones.occupantCount(level,a)==1,"unloaded person still reserves a place");
            h.assertTrue(TownHousing.change(level,town,actor,TownHousing.view(level,town).revision(),one,b.id(),null).changed()==1,"move unloaded resident");
            var directory=TownResidentDirectory.get(level);var tag=directory.save(new CompoundTag(),level.registryAccess());
            var saved=TownResidentDirectory.load(tag,level.registryAccess());
            h.assertTrue(b.id().equals(saved.housing(id).zone())&&saved.bedFacts.containsKey(a.id()),"roster and observed bed data round trip");
            for(var it:tag.getList("Members",net.minecraft.nbt.Tag.TAG_COMPOUND)){var row=(CompoundTag)it;if(row.getUUID("Resident").equals(id))row.remove("Housing");}
            var legacy=TownResidentDirectory.load(tag,level.registryAccess());
            h.assertTrue(legacy.resident(town.id(),id)!=null&&legacy.housing(id)==null,"old member remains present with explicitly unknown housing");
            r=resident(h,2,town.id(),ProfessionType.WORKER);r.setUUID(id);r.getIdentity().setHousing(a.id(),1);add(h,r);
            h.assertTrue(b.id().equals(r.getIdentity().housingZoneId()),"stale entity cannot reverse an offline assignment");
            r.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
            h.assertTrue(TownHousing.change(level,town,actor,TownHousing.view(level,town).revision(),one,null,null).changed()==1,"release while unloaded");
            r=resident(h,2,town.id(),ProfessionType.WORKER);r.setUUID(id);r.getIdentity().setHousing(b.id(),2);add(h,r);
            h.assertTrue(r.getIdentity().housingZoneId()==null && HousingZones.occupantCount(level,b)==0,"explicit release survives stale entity reload");
            r.die(level.damageSources().genericKill());h.assertTrue(directory.resident(town.id(),id)==null,"accepted death drops formal membership");
        } finally { if(!r.isRemoved())r.discard();TownMembership.disband(level,town.id()); }
        h.succeed();
    }
    @GameTest(template=ROOM)
    public static void oldUnknownMemberOnlyReservesUncertainPlaces(GameTestHelper h) {
        var level=h.getLevel();var town=town(h,0);var actor=UUID.randomUUID();town.addMember(actor,"Member");
        var a=housingBed(h,town,1);var b=housingBed(h,town,2);var c=housingBed(h,town,4);
        // Increase the FIRST registered zone to include both physical heads, not counted twice in b.
        town.resizeZone(TownWandMode.HOUSING,a.id(),a.min(),b.max());
        var r=resident(h,1,town.id(),ProfessionType.WORKER);var legacy=resident(h,2,town.id(),ProfessionType.SCHOLAR);
        var d=TownResidentDirectory.get(level);var ds=level.getServer().overworld().getDataStorage();
        var one=java.util.List.of(r.getUUID());
        try{
            add(h,r);add(h,legacy);legacy.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
            var tag=d.save(new CompoundTag(),level.registryAccess());
            for(var item:tag.getList("Members",net.minecraft.nbt.Tag.TAG_COMPOUND)){
                var n=(CompoundTag)item;if(n.getUUID("Resident").equals(legacy.getUUID()))n.remove("Housing");
            }
            var restored=TownResidentDirectory.load(tag,level.registryAccess());
            ds.set("bmfstown_town_residents",restored); // same-thread, restored in finally
            var view=TownHousing.view(level,town);
            h.assertTrue(view.residents().stream().filter(p->!p.known()).count()==1
                    &&view.homes().stream().anyMatch(p->p.id().equals(a.id())&&p.beds()==2),"old save with one unobserved member and two real beds");
            var uncertain=TownHousing.change(level,town,actor,view.revision(),one,c.id(),null);
            h.assertTrue("unknown".equals(uncertain.code())&&uncertain.available()==0,"one bed for one unknown is not provably free");
            h.assertTrue(TownHousing.change(level,town,actor,view.revision(),one,a.id(),null).changed()==1,"two beds minus one unknown still has one definite place");
            h.assertTrue(TownHousing.change(level,town,actor,TownHousing.view(level,town).revision(),one,null,null).changed()==1
                    &&restored.housing(legacy.getUUID())==null,"release does not alter unknown resident");
        } finally{
            ds.set("bmfstown_town_residents",d);r.discard();if(!legacy.isRemoved())legacy.discard();
            TownMembership.disband(level,town.id());TownHousing.forgetView(level,town.id());
        }
        h.succeed();
    }
    @GameTest(template=ROOM)
    public static void housingFollowsFormalMembershipAcrossDimensionRemoval(GameTestHelper h) {
        var level=h.getLevel();var town=town(h,0);var actor=UUID.randomUUID();town.addMember(actor,"Member");
        var home=housingBed(h,town,1);
        var guard=resident(h,2,town.id(),ProfessionType.WARRIOR);var other=resident(h,3,town.id(),ProfessionType.WORKER);
        var directory=TownResidentDirectory.get(level);
        var id=guard.getUUID();var one=java.util.List.of(id);var two=java.util.List.of(other.getUUID());
        try{
            add(h,guard);add(h,other);var view=TownHousing.view(level,town);
            h.assertTrue(TownHousing.change(level,town,actor,view.revision(),one,home.id(),null).changed()==1,"reserve a real bed");
            guard.setWorkMode(com.bmf.bmfstown.entity.WorkMode.FOLLOW,UUID.randomUUID(),null);
            String name=guard.getName().getString();String skin=guard.getSkinId();
            guard.remove(Entity.RemovalReason.CHANGED_DIMENSION);
            h.assertTrue(directory.resident(town.id(),id)!=null&&HousingZones.occupantCount(level,home)==1
                    &&directory.resident(town.id(),id).name().equals(name)&&directory.housing(id).skin().equals(skin),
                    "following dimension departure preserves formal registry, housing and appearance");
            h.assertTrue("full".equals(TownHousing.change(level,town,actor,TownHousing.view(level,town).revision(),two,home.id(),null).code()),
                    "bed cannot be assigned a second time while its resident follows a player");
            guard=resident(h,2,town.id(),ProfessionType.WARRIOR);guard.setUUID(id);guard.setWorkMode(com.bmf.bmfstown.entity.WorkMode.FOLLOW,actor,null);
            add(h,guard);
            h.assertTrue(home.id().equals(guard.getIdentity().housingZoneId()),"returning follower consumes the authoritative record");
            guard.setWorkMode(com.bmf.bmfstown.entity.WorkMode.NONE,null,null);
            guard.remove(Entity.RemovalReason.CHANGED_DIMENSION);
            h.assertTrue(directory.resident(town.id(),id)==null&&HousingZones.occupantCount(level,home)==0,"ordinary dimension departure retains original leave semantics");
        } finally { if(!guard.isRemoved())guard.discard();other.discard();TownMembership.disband(level,town.id()); }
        h.succeed();
    }
}
