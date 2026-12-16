package com.bmf.bmfstown.pet;

import com.bmf.bmfstown.config.Speeds;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.EventType;
import com.bmf.bmfstown.entity.domain.Events;
import com.bmf.bmfstown.entity.domain.ThoughtText;
import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.leisure.LeisureActivity;
import com.bmf.bmfstown.preference.PreferenceContent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.Animal;

import java.util.List;
import java.util.Set;

/** Searches once when the leisure lottery offers this activity. Never commands or claims the animal. */
public final class PetActivity implements LeisureActivity {
    static final int WATCH = 40;
    private Mob animal;
    private int elapsed;
    private int watched;
    private long lastWatch = Long.MIN_VALUE;

    enum Interest { NONE, OWN, FAVORITE, OWN_FAVORITE }

    static Interest interest(Resident r, ServerLevel level, Mob subject) {
        if (subject == null || subject.level() != level || !subject.isAlive() || !subject.isAddedToLevel()
                || subject == r || subject.isPassenger() || subject.isVehicle() || subject.isLeashed()
                || subject.getTarget() != null || subject.isOnFire() || subject.hurtTime > 0) return Interest.NONE;
        boolean own = subject instanceof Animal a && Companions.supported(a) && !Companions.playerOwned(a)
                && a.getUUID().equals(CompanionData.get(level).petOf(r.getUUID()));
        boolean liked = false;
        for (String id : PreferenceContent.entityMatches(level, subject.getType())) {
            if (!id.startsWith("bmfstown:animal/")) continue;
            if (r.dislikesPreference(id)) return Interest.NONE;
            if (r.likesPreferenceAny(Set.of(id))) liked = true;
        }
        if ((own || liked) && subject.getPersistentData().hasUUID("BmfCaravanVisit")) return Interest.NONE;
        if (own) return liked ? Interest.OWN_FAVORITE : Interest.OWN;
        return liked ? Interest.FAVORITE : Interest.NONE;
    }

    @Override
    public boolean canStart(Resident r, ServerLevel level) {
        if (!r.isAlive() || r.isUnderThreat() || r.getIdentity().isForeignVisitor()
                || !r.getStatus().hasDailyRoom(EventType.ANIMAL_INTERACTION)) return false;
        double best = 144.0;
        animal = null;
        for (Mob mob : level.getEntitiesOfClass(Mob.class, r.getBoundingBox().inflate(12))) {
            double distance = r.distanceToSqr(mob);
            if (distance > best || interest(r, level, mob) == Interest.NONE || !r.hasLineOfSight(mob)) continue;
            best = distance;
            animal = mob;
        }
        return animal != null;
    }

    @Override
    public boolean start(Resident r, ServerLevel level) {
        if (animal == null) return false;
        return r.distanceToSqr(animal) <= 6.25 || r.getNavigation().moveTo(animal, Speeds.normal());
    }

    @Override
    public boolean tick(Resident r, ServerLevel level) {
        if (animal == null || !r.isAlive() || r.isUnderThreat() || !animal.isAlive()
                || animal.level() != level || !animal.isAddedToLevel() || r.distanceToSqr(animal) > 256
                || ++elapsed > 240 || !r.getStatus().hasDailyRoom(EventType.ANIMAL_INTERACTION)) {
            abort(r, level);
            return false;
        }
        r.getLookControl().setLookAt(animal, 30F, 30F);
        if (r.distanceToSqr(animal) > 6.25 || !r.hasLineOfSight(animal)) {
            watched = 0;
            if (elapsed % 10 == 0 && !r.getNavigation().moveTo(animal, Speeds.normal())) {
                abort(r, level);
                return false;
            }
            return true;
        }
        r.getNavigation().stop();
        double x = animal.getX() - r.getX(), z = animal.getZ() - r.getZ();
        float yaw = (float) (Math.toDegrees(Math.atan2(z, x)) - 90);
        if (x * x + z * z > 0.04 && Math.abs(Mth.wrapDegrees(yaw - r.getYHeadRot())) > 45) {
            watched = 0;
            return true;
        }
        long now = level.getGameTime();
        if (now == lastWatch) return true;
        if (now != lastWatch + 1) watched = 0;
        lastWatch = now;
        com.bmf.bmfstown.leisure.LeisureIcon.PET.signal(r);
        if (++watched < WATCH) return true;
        complete(r, level);
        abort(r, level);
        return false;
    }

    @Occurrence(value = "pet.interact", topic = "leisure")
    private void complete(Resident r, ServerLevel level) {
        Interest kind = interest(r, level, animal);
        if (kind == Interest.NONE) return;
        Component label = animal.hasCustomName() ? Component.translatable("pet.bmfstown.named",
                animal.getType().getDescription(), animal.getName().getString()) : animal.getType().getDescription();
        String thought = switch (kind) {
            case OWN_FAVORITE -> "pet_favorite";
            case OWN -> "pet_together";
            default -> "animal_interaction";
        };
        if (Events.happenWith(r, level, EventType.ANIMAL_INTERACTION, kind == Interest.OWN_FAVORITE ? 3.0 : 2.0,
                new Events.Args(thought, ThoughtText.label(label), null, null, null, null, List.of(label)))) {
            var species = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(animal.getType());
            com.bmf.bmfstown.preference.PreferenceMasquerade.reveal(r, level,
                    java.util.Set.of(com.bmf.bmfstown.preference.PreferenceContent.id("animal", species)));
        }
    }

    @Override
    public void abort(Resident r, ServerLevel level) {
        if (animal != null) r.getNavigation().stop();
        animal = null;
        watched = 0;
        elapsed = 0;
        lastWatch = Long.MIN_VALUE;
    }
}
