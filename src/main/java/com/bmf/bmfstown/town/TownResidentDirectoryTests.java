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

}
