package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.TraitState;
import com.bmf.bmfstown.entity.profile.TraitType;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.LinkedHashMap;
import java.util.UUID;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class GuestTraitMigrationTests {
    @GameTest(template = "smoketests.empty3x3x3")
    public static void retiredGuestPrimaryUsesItineraryIdentity(GameTestHelper h) {
        var level = h.getLevel();
        var data = ForeignVisitsData.get(level);
        var faction = UUID.randomUUID();
        var town = UUID.randomUUID();
        var trip = UUID.randomUUID();
        var pos = h.absolutePos(new BlockPos(1, 1, 1));
        var old = ForeignVisits.newResident(level, pos, null);
        old.getIdentity().markForeignVisit(trip, town);
        old.getTraitState().setTraitForCommand(TraitType.RAMBLER);
        var guestId = old.getUUID();
        var anonymousId = UUID.randomUUID();
        var legacy = old.saveWithoutId(new CompoundTag());
        var before = ForeignVisits.archive(old);
        var byGuest = migrated(before, guestId);
        var personId = UUID.randomUUID();
        // 选异于临时实体重抽结果的长期编号，避免偶然命中同一特性掩盖错误。
        for (int i = 0; i < 128 && primary(byGuest).equals(primary(migrated(before, personId))); i++) {
            personId = UUID.randomUUID();
        }
        var byPerson = migrated(before, personId);
        var roster = new LinkedHashMap<UUID, Boolean>();
        roster.put(guestId, true);
        roster.put(anonymousId, false);
        var route = new ForeignVisitsData.Route(faction, town);
        var guest = ForeignVisits.newResident(level, pos, legacy);
        var anonTag = legacy.copy();
        anonTag.putUUID("UUID", anonymousId);
        var anonymous = ForeignVisits.newResident(level, pos.east(), anonTag);
        try {
            h.assertTrue(guest.getTraitState().trait() == TraitType.RAMBLER, "在途实体读取时提前以临时编号重抽");
            data.factions.put(faction, new ForeignVisitsData.Faction(faction, "外镇", personId, byPerson, false));
            data.visits.put(trip, new ForeignVisitsData.Visit(trip, route,
                    level.getServer().overworld().getDayTime() + 24000L, roster));
            h.assertTrue(level.addFreshEntity(guest) && level.addFreshEntity(anonymous), "测试访客未能入图");
            h.assertTrue(personId.equals(ForeignVisits.personId(guest)) && ForeignVisits.personId(anonymous) == null,
                    "未按实际出访单区分具名与普通访客");
            check(h, guest, byPerson, "具名在途访客与长期档案主特性不同");
            check(h, anonymous, migrated(before, anonymousId), "普通队员未按自身编号迁移");
            ForeignVisits.checkpointGuest(data, guest);
            ForeignVisits.checkpointGuest(data, anonymous);
            h.assertTrue(primary(data.factions.get(faction).person()).equals(primary(byPerson)), "旅途中回写污染人物档案");
            var reread = ForeignVisits.newResident(level, pos, guest.saveWithoutId(new CompoundTag()));
            check(h, reread, byPerson, "回读重复迁移");
        } finally {
            if (guest.isAddedToLevel()) guest.discard();
            if (anonymous.isAddedToLevel()) anonymous.discard();
            data.visits.remove(trip);
            data.factions.remove(faction);
            data.invalidatePersonIndex();
            data.setDirty();
        }
        h.succeed();
    }

    @GameTest(template = "smoketests.empty3x3x3")
    public static void dylarScheduleSurvivesReissuedEntityId(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(1, 1, 1));
        long original = level.getDayTime();
        var first = ForeignVisits.newResident(level, pos, null);
        first.getTraitState().setTraitForCommand(TraitType.DYLAR);
        first.getStatus().setMood(40);
        try {
            long today = Math.max(7, Math.floorDiv(original, 24000L) + 1);
            long phase = Math.floorMod(first.getUUID().hashCode(), 7);
            long loss = today + Math.floorMod(phase - today, 7);
            level.setDayTime((loss - 1) * 24000L);
            com.bmf.bmfstown.entity.DylarMemory.tick(level, first);
            var archive = ForeignVisits.archive(first);
            h.assertTrue(!archive.hasUUID("UUID"), "访客实体编号必须允许替换");
            // 确定性反例：新实体按编号推导的失忆日恰比原来晚一天。
            archive.putUUID("UUID", new UUID(0, (phase + 1) % 7));
            level.setDayTime(loss * 24000L);
            var second = ForeignVisits.newResident(level, pos, archive);
            com.bmf.bmfstown.entity.DylarMemory.tick(level, second);
            h.assertTrue(second.dylarActive() && second.getGrowth().abilitiesSuppressed(),
                    "未历过首次失忆也应沿用初次出访排期，面板、服务器须一致");
            var old = ForeignVisits.archive(second);
            old.getCompound("NeoForgeData").remove("bmfstown:dylar_phase");
            old.putUUID("UUID", new UUID(0, (phase + 1) % 7));
            level.setDayTime((loss + 1) * 24000L);
            var third = ForeignVisits.newResident(level, pos, old);
            com.bmf.bmfstown.entity.DylarMemory.tick(level, third);
            com.bmf.bmfstown.entity.DylarMemory.tick(level, third);
            h.assertTrue(!third.dylarActive() && !third.getGrowth().abilitiesSuppressed()
                    && third.getStatus().mood() == 50, "旧档按待恢复日还原，不能换号后连忘两天或重复领奖");
        } finally {
            level.setDayTime(original);
        }
        h.succeed();
    }

    private static CompoundTag migrated(CompoundTag old, UUID id) {
        var copy = old.copy();
        if (!TraitState.migrateRetiredArchive(copy, id)) throw new AssertionError("旧档夹具未命中");
        return copy;
    }

    private static String primary(CompoundTag archive) {
        return archive.getCompound("Domains").getCompound("Trait").getString("TraitId");
    }

    private static void check(GameTestHelper h, Resident guest, CompoundTag expected, String message) {
        var actual = guest.getTraitState().trait();
        h.assertTrue(actual != null && !actual.isRetiredPrimary() && actual.id().equals(primary(expected)), message);
    }
}
