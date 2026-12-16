package com.bmf.bmfstown.pet;

import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.EventType;
import com.bmf.bmfstown.entity.domain.Events;
import com.bmf.bmfstown.entity.domain.MemoryState;
import com.bmf.bmfstown.entity.domain.ThoughtText;
import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.preference.PreferenceContent;
import com.bmf.bmfstown.town.GraveyardData;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.animal.Animal;

import java.util.Set;
import java.util.UUID;

/** The caller validates trade authorization and payment. No ownership is inferred from mere proximity. */
public final class Companions {
    private Companions() {}

    public record Review(boolean allowed, boolean liked, String reason) {}

    public static boolean supported(Animal animal) {
        if (animal == null) return false;
        var type = animal.getType();
        return type == EntityType.WOLF || type == EntityType.CAT || type == EntityType.FOX
                || type == EntityType.RABBIT || type == EntityType.PARROT;
    }

    public static boolean registered(Animal animal) {
        return supported(animal) && animal.level() instanceof ServerLevel level
                && CompanionData.get(level).lookup(animal.getUUID()) != null;
    }

    public static boolean hasPet(Resident owner) {
        return owner != null && owner.level() instanceof ServerLevel level
                && CompanionData.get(level).petOf(owner.getUUID()) != null;
    }

    static boolean playerOwned(Animal animal) {
        return animal instanceof TamableAnimal tame && (tame.isTame() || tame.getOwnerUUID() != null);
    }

    static String preference(Animal animal) {
        return PreferenceContent.id("animal", BuiltInRegistries.ENTITY_TYPE.getKey(animal.getType()));
    }

    public static Review review(Resident owner, Animal animal) {
        if (!supported(animal)) return new Review(false, false, "pet.bmfstown.unsupported");
        if (owner == null || !(owner.level() instanceof ServerLevel level) || !level.getServer().isSameThread()
                || owner.level() != animal.level() || !owner.isAlive() || !owner.isAddedToLevel()
                || owner.getIdentity().townId() == null || owner.getIdentity().isWanderer()
                || owner.getIdentity().isForeignVisitor()) return new Review(false, false, "pet.bmfstown.unavailable");
        String id = preference(animal);
        boolean likes = owner.likesPreferenceAny(Set.of(id));
        if (!animal.isAlive() || !animal.isAddedToLevel() || animal.isPassenger() || animal.isVehicle()
                || animal.getLeashData() != null) return new Review(false, likes, "pet.bmfstown.busy");
        if (playerOwned(animal) || registered(animal)) return new Review(false, likes, "pet.bmfstown.owned");
        if (hasPet(owner) || KnightDogs.knight(owner)) return new Review(false, likes, "pet.bmfstown.full");
        if (CompanionData.get(level).pending(owner.getUUID()) != null)
            return new Review(false, likes, "pet.bmfstown.unavailable");
        if (owner.dislikesPreference(id)) return new Review(false, false, "pet.bmfstown.disliked");
        return new Review(true, likes, "");
    }

    @Occurrence(value = "pet.adopt", topic = "pet")
    public static boolean adopt(Resident owner, Animal animal) {
        if (!review(owner, animal).allowed()) return false;
        var level = (ServerLevel) owner.level();
        if (!CompanionData.get(level).add(animal.getUUID(), CompanionData.Bond.atHome(owner, null))) return false;
        AnimalNames.ensureNamed(animal);
        animal.setPersistenceRequired();
        animal.setTarget(null);
        CompanionGoal.attach(animal);
        var fact = snapshot(animal, level);
        if (remember(owner, level, fact, false)) {
            Events.happen(owner, level, EventType.PET_ADOPTED, null, ThoughtText.label(label(fact)));
        }
        return true;
    }

    /** Called only after the death cancellation check. In particular discard/unload never releases a pet. */
    @Occurrence(value = "pet.death", topic = "life.death", resumes = "pet.adopt")
    public static void onDeath(LivingEntity victim) {
        if (!(victim.level() instanceof ServerLevel level)) return;
        if (victim instanceof Resident owner && hasPet(owner)) {
            var ledger = CompanionData.get(level);
            ledger.endKnight(ledger.petOf(owner.getUUID()));
            UUID grave = GraveyardData.get(level).latestDeath(owner.getUUID());
            CompanionData.get(level).updateHome(owner, grave == null ? owner.getUUID() : grave);
        } else if (victim instanceof Animal animal && registered(animal)) {
            if (KnightDogs.fall(level, animal)) return;
            UUID id = CompanionData.get(level).lose(snapshot(animal, level));
            if (id == null) return;
            for (ServerLevel world : level.getServer().getAllLevels()) {
                if (world.getEntity(id) instanceof Resident owner && owner.isAlive()) {
                    claim(owner, world);
                    break;
                }
            }
        }
    }

    @Occurrence(value = "pet.loss.received", topic = "pet", resumes = "pet.death")
    static void claim(Resident owner, ServerLevel level) {
        var data = CompanionData.get(level);
        var loss = data.pending(owner.getUUID());
        if (loss == null || !owner.isAlive()) return;
        if (remember(owner, level, loss, true)) {
            Events.happen(owner, level, EventType.PET_LOST, null, ThoughtText.label(label(loss)));
        }
        data.acknowledge(owner.getUUID(), loss);
    }

    private static CompanionData.Loss snapshot(Animal animal, ServerLevel level) {
        return new CompanionData.Loss(animal.getUUID(), animal.hasCustomName() ? animal.getName().getString() : "",
                animal.getType().getDescriptionId(), TownCalendar.absoluteDay(level));
    }

    private static Component label(CompanionData.Loss fact) {
        Component kind = Component.translatable(fact.species());
        return fact.name().isBlank() ? kind : Component.translatable("pet.bmfstown.named", kind, fact.name());
    }

    private static boolean remember(Resident owner, ServerLevel level, CompanionData.Loss fact, boolean loss) {
        var evidence = new MemoryState.Evidence(owner.getUUID(), owner.getName().getString(), null, "",
                owner.getIdentity().townId(), "", level.dimension().location().toString(),
                owner.blockPosition().asLong(), 0, 0, fact.animal().toString(), "pet", label(fact));
        String object = fact.name().isBlank() ? "一只伴宠" : "伴宠「" + fact.name() + "」";
        String text = loss ? "得知自己的" + object + "离世了。" : "收养了" + object + "。";
        return owner.getMemoryState().remember((loss ? "pet:lost:" : "pet:adopted:") + fact.animal(),
                TownCalendar.absoluteDay(level), text, fact.day(), evidence);
    }
}
