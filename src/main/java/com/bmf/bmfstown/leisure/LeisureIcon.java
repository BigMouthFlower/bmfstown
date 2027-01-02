package com.bmf.bmfstown.leisure;

import com.bmf.bmfstown.entity.Resident;
import net.minecraft.server.level.ServerLevel;

/** Ephemeral activity signals; no activity is selected, advanced or credited here. */
public enum LeisureIcon {
    WALK, PAIR, OUTING, WAIT, FIRE, DRINK, LOUNGE, READ, STUDY, TEACH, LEARN, PLAZA, SPAR, WATCH, PET, SHELTER, PREPARE, COLLECT, EAT;

    private static final LeisureIcon[] ALL = values();

    public void signal(Resident resident) {
        if (resident.level() instanceof ServerLevel level && resident.getLeisureGoal() != null)
            resident.getLeisureGoal().signal(this, level.getGameTime());
    }

    public long stamp(long now) {
        return (now << 8) | (ordinal() + 1);
    }

    boolean matches(long stamp) {
        return (stamp & 255) == ordinal() + 1;
    }

    public static LeisureIcon visible(long stamp, long now) {
        int id = (int) (stamp & 255);
        long age = now - (stamp >>> 8);
        if (id == 0 || id > ALL.length || age < 0 || age >= 1200) return null;
        LeisureIcon icon = ALL[id - 1];
        // The brief staged scene must not go dark just before the signal to start.
        if (icon.isBoutScene()) return age < 240 ? icon : null;
        return age % 240 < 52 ? icon : null;
    }

    public boolean isBoutScene() {
        return this == PREPARE || this == SPAR || this == WATCH;
    }
}
