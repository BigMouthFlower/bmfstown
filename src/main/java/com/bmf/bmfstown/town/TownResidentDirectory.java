package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 服务端正式镇籍的可重建索引；保存稳定居民 UUID、所属镇、职业 ID；战士另缓存离线列表所需的外观，不作为操作授权。
 * 旧档从真实实体入图逐步建索引，不扫描世界、区块文件或实体，也不强制加载区块。
 */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class TownResidentDirectory extends SavedData {
    private final Map<UUID, UUID> townByPerson = new HashMap<>();
    private final Map<UUID, Map<UUID, ProfessionType>> peopleByTown = new HashMap<>();

    /** Stable roster metadata. It contains no live equipment, location or task state. */
    public record Member(UUID id, String name, ProfessionType profession) {}
    private final Map<UUID, String> memberNames = new HashMap<>();

    public java.util.List<Member> residents(UUID town) {
        var members = peopleByTown.get(town);
        if (members == null) return java.util.List.of();
        return members.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .map(e -> member(e.getKey(), e.getValue())).toList();
    }

    public Member resident(UUID town, UUID id) {
        var members = peopleByTown.get(town);
        var profession = members == null ? null : members.get(id);
        return profession == null ? null : member(id, profession);
    }

    private Member member(UUID id, ProfessionType profession) {
        String name = memberNames.get(id);
        if (name == null && profession == ProfessionType.WARRIOR) name = warriorNames.get(id);
        if (name == null && profession == ProfessionType.BOOKKEEPER && clerks.containsKey(id)) {
            name = clerks.get(id).name();
        }
        return new Member(id, name == null || name.isBlank() ? id.toString() : name, profession);
    }

    private void rememberMember(Resident resident) {
        UUID id = resident.getUUID();
        String name = resident.getName().getString();
        if (!name.equals(memberNames.put(id, name))) setDirty();
    }

    public record Warrior(UUID id, String skin, boolean dogRider) {}
    private final Map<UUID, Warrior> warriorCards = new HashMap<>();

    /** Includes unloaded warriors. Only a live entity can authorize an assignment. */
    public java.util.List<Warrior> warriors(UUID town) {
        var members = peopleByTown.get(town);
        if (members == null) return java.util.List.of();
        return members.entrySet().stream().filter(e -> e.getValue() == ProfessionType.WARRIOR)
                .map(Map.Entry::getKey).sorted()
                .map(id -> warriorCards.getOrDefault(id, new Warrior(id, "", false))).toList();
    }

    private final Map<UUID,String> warriorNames = new HashMap<>();
    public String warriorName(UUID id) {return warriorNames.getOrDefault(id,id.toString());}
    private void rememberWarrior(Resident resident) {
        UUID id = resident.getUUID();
        if (resident.getIdentity().profession() != ProfessionType.WARRIOR) return;
        String name = resident.getName().getString();
        if (!name.equals(warriorNames.put(id,name))) setDirty();
        var card = new Warrior(id, resident.getSkinId(), com.bmf.bmfstown.pet.KnightDogs.knight(resident));
        if (!card.equals(warriorCards.put(id, card))) setDirty();
    }

    /** Last observed roster entry, not a substitute for a loaded resident. Unloading preserves it;
     * a genuine death, relocation or profession change removes it. */
    public record Clerk(UUID id, String name, int tier) {}
    private final Map<UUID,Clerk> clerks = new HashMap<>();

    public Clerk clerk(UUID town, UUID id) {
        var members = peopleByTown.get(town);
        if (members == null || members.get(id) != ProfessionType.BOOKKEEPER) return null;
        return clerks.getOrDefault(id, new Clerk(id, "", 0));
    }

    public Clerk firstClerk(UUID town) {
        var members = peopleByTown.get(town);
        return members == null ? null : members.entrySet().stream()
                .filter(e -> e.getValue() == ProfessionType.BOOKKEEPER)
                .map(Map.Entry::getKey).min(UUID::compareTo).map(id -> clerk(town,id)).orElse(null);
    }

    private void rememberClerk(Resident resident) {
        var id = resident.getUUID();
        if (resident.getIdentity().profession() != ProfessionType.BOOKKEEPER) return;
        var card = new Clerk(id, resident.getName().getString(), resident.getGrowth()
                .skillTier(com.bmf.bmfstown.entity.profile.SkillType.BOOKKEEPING));
        if (!card.equals(clerks.put(id,card))) setDirty();
    }

    public record Population(int residents, int professions) {}
    private static final Population EMPTY = new Population(0, 0);

    public static TownResidentDirectory get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(
                new Factory<>(TownResidentDirectory::new, TownResidentDirectory::load), "bmfstown_town_residents");
    }

    /** 实体首次入图或所属镇/职业已经真实变更时调用。临时档案、快照和外镇来客不入表。 */
    public static void observe(Resident resident) {
        if (!(resident.level() instanceof ServerLevel level) || !level.getServer().isSameThread()
                || !resident.isAddedToLevel() || resident.isRemoved()
                || level.getEntity(resident.getUUID()) != resident || !resident.isAlive()) return;
        var identity = resident.getIdentity();
        UUID townId = identity.townId();
        var town = townId == null ? null : TownSaveData.get(level).findTown(townId);
        var directory = get(level);
        UUID prev = directory.townByPerson.get(resident.getUUID());
        if (prev == null && townId != null && (identity.profession()!=ProfessionType.WARRIOR || identity.isForeignVisitor() || identity.isWanderer()))
            GuardSquads.forget(level,townId,resident.getUUID());
        if (prev != null && (!prev.equals(townId) || identity.isForeignVisitor() || identity.isWanderer() || identity.profession()!=ProfessionType.WARRIOR))
            GuardSquads.forget(level, prev, resident.getUUID());
        if (identity.isForeignVisitor() || identity.isWanderer() || town == null
                || !town.dimension().equals(level.dimension().location().toString())) {
            directory.forget(resident.getUUID());
        } else {
            directory.put(resident.getUUID(), town.id(), identity.profession());
            directory.rememberMember(resident);
            directory.rememberWarrior(resident);
            directory.rememberClerk(resident);
            if (identity.profession()==ProfessionType.WARRIOR) GuardSquads.consume(level, town, resident);
        }
    }

    /** 已越过可取消的原版死亡入口；不会因为一次取消的死亡或暂时零血清除镇籍。 */
    public static void acceptedDeath(ServerLevel level, Resident resident) {
        if (level.getEntity(resident.getUUID()) == resident) {
            GuardSquads.forget(level,resident.getIdentity().townId(),resident.getUUID());
            get(level).forget(resident.getUUID());
        }
    }

    /** 只因真实销毁或迁往其他维度删除；正常卸载（包括服务器停止）保留。 */
    @SubscribeEvent
    public static void onLeaveLevel(EntityLeaveLevelEvent event) {
        if (!(event.getEntity() instanceof Resident resident) || !(event.getLevel() instanceof ServerLevel level)) return;
        var reason = resident.getRemovalReason();
        if (reason == null) return;
        var directory = get(level);
        if (!reason.shouldDestroy() && reason != Entity.RemovalReason.CHANGED_DIMENSION) {
            if (directory.townByPerson.containsKey(resident.getUUID())) {
                directory.rememberMember(resident);
                directory.rememberWarrior(resident);
                directory.rememberClerk(resident);
            }
            return;
        }
        UUID townId = directory.townByPerson.get(resident.getUUID());
        var town = townId == null ? null : TownSaveData.get(level).findTown(townId);
        if (town != null && town.dimension().equals(level.dimension().location().toString())) {
            if (reason.shouldDestroy()) GuardSquads.forget(level,townId,resident.getUUID());
            directory.forget(resident.getUUID());
        }
    }

    public Population population(UUID town) {
        var members = peopleByTown.get(town);
        if (members == null) return EMPTY;
        var jobs = EnumSet.noneOf(ProfessionType.class);
        for (var job : members.values()) {
            if (job.isReal()) jobs.add(job);
        }
        return new Population(members.size(), jobs.size());
    }

    void forgetTown(UUID town) {
        var members = peopleByTown.remove(town);
        if (members != null) {
            members.keySet().forEach(townByPerson::remove);
            members.keySet().forEach(warriorCards::remove);
            members.keySet().forEach(clerks::remove);
            members.keySet().forEach(warriorNames::remove);
            members.keySet().forEach(memberNames::remove);
            setDirty();
        }
    }

    private void put(UUID person, UUID town, ProfessionType job) {
        if (job != ProfessionType.BOOKKEEPER) clerks.remove(person);
        if (job != ProfessionType.WARRIOR) {warriorCards.remove(person);warriorNames.remove(person);}
        var previousTown = townByPerson.put(person, town);
        if (previousTown != null && !previousTown.equals(town)) unlink(person, previousTown);
        var previousJob = peopleByTown.computeIfAbsent(town, ignored -> new HashMap<>()).put(person, job);
        if (!town.equals(previousTown) || previousJob != job) setDirty();
    }

    private void forget(UUID person) {
        memberNames.remove(person);
        clerks.remove(person);
        warriorNames.remove(person);
        warriorCards.remove(person);
        var town = townByPerson.remove(person);
        if (town != null) {
            unlink(person, town);
            setDirty();
        }
    }

    private void unlink(UUID person, UUID town) {
        var bucket = peopleByTown.get(town);
        bucket.remove(person);
        if (bucket.isEmpty()) peopleByTown.remove(town);
    }

    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        var rows = new ListTag();
        peopleByTown.forEach((town, members) -> members.forEach((person, job) -> {
            var row = new CompoundTag();
            row.putUUID("Resident", person);
            row.putUUID("Town", town);
            row.putString("Profession", job.getSerializedName());
            if (memberNames.containsKey(person)) row.putString("Name", memberNames.get(person));
            var clerk = clerks.get(person);
            if (clerk != null) {row.putString("ClerkName",clerk.name());row.putInt("ClerkTier",clerk.tier());}
            var warrior = warriorCards.get(person);
            if (warrior != null) {
                if (warriorNames.containsKey(person)) row.putString("WarriorName",warriorNames.get(person));
                row.putString("WarriorSkin", warrior.skin());
                row.putBoolean("DogRider", warrior.dogRider());
            }
            rows.add(row);
        }));
        tag.put("Members", rows);
        return tag;
    }

    public static TownResidentDirectory load(CompoundTag tag, HolderLookup.Provider registries) {
        var result = new TownResidentDirectory();
        for (Tag entry : tag.getList("Members", Tag.TAG_COMPOUND)) {
            var row = (CompoundTag) entry;
            if (row.hasUUID("Resident") && row.hasUUID("Town")) {
                UUID id = row.getUUID("Resident");
                var job = ProfessionType.byName(row.getString("Profession"));
                result.put(id, row.getUUID("Town"), job);
                if (row.contains("Name", Tag.TAG_STRING)) result.memberNames.put(id, row.getString("Name"));
                if(job == ProfessionType.BOOKKEEPER && row.contains("ClerkName"))
                    result.clerks.put(id,new Clerk(id,row.getString("ClerkName"),row.getInt("ClerkTier")));
                if(job == ProfessionType.WARRIOR && row.contains("WarriorName"))result.warriorNames.put(id,row.getString("WarriorName"));
                if (job == ProfessionType.WARRIOR && row.contains("WarriorSkin"))
                    result.warriorCards.put(id, new Warrior(id, row.getString("WarriorSkin"), row.getBoolean("DogRider")));
            }
        }
        result.setDirty(false);
        return result;
    }
}
