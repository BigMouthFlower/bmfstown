package com.bmf.bmfstown.entity;

/** Server-selected work in progress, not an occupation badge. Writing retains the dedicated scholar flag. */
public enum WorkIcon {
    CRAFT(1), FIREWORKS(2), BREW(3), MASONRY(4), FIND(5), TAVERN(6), PATROL(7), MUSIC(8),
    SMITH(9), FARMING(18), COOKING(19);

    private final int id;
    // The wire ID is stable, not an ordinal. Retired smith stages 10..16
    // resolve to the same active-work icon; obsolete wait (17) has no bubble.
    private static final WorkIcon[] BY_ID = new WorkIcon[20];
    static {
        for (WorkIcon icon : values()) BY_ID[icon.id] = icon;
        java.util.Arrays.fill(BY_ID, 10, 17, SMITH);
    }

    WorkIcon(int id) {
        this.id = id;
    }

    public static WorkIcon fromId(int id) {
        return id >= 1 && id < BY_ID.length ? BY_ID[id] : null;
    }

    // MOVE goals are exclusive. Only the current icon owner may withdraw its signal.
    void set(Resident resident, boolean active) {
        if (active) {
            if (resident.workIconId() != id) resident.setWorkIconId(id);
        } else if (fromId(resident.workIconId()) == this || (this == SMITH && resident.workIconId() == 17)) {
            resident.setWorkIconId(0);
        }
    }

    void workshop(Resident resident, boolean active) {
        resident.setWorkerVisual(active);
        set(resident, active);
    }
}
