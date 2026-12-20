package com.bmf.bmfstown.entity;

/** Server-selected work in progress, not an occupation badge. Writing retains the dedicated scholar flag. */
public enum WorkIcon {
    CRAFT(1), FIREWORKS(2), BREW(3), MASONRY(4), FIND(5), TAVERN(6), PATROL(7), MUSIC(8),
    SMITH_REPAIR(9), SMITH_HEAT(10), SMITH_HAMMER(11), SMITH_TEMPER(12), SMITH_QUENCH(13), SMITH_LAMINATE(14), SMITH_ASSEMBLE(15), SMITH_DISMANTLE(16), SMITH_WAIT(17);

    private final int id;
    private static final WorkIcon[] BY_ID = values();

    WorkIcon(int id) {
        this.id = id;
    }

    public static WorkIcon fromId(int id) {
        if (id < 1 || id > BY_ID.length) return null;
        WorkIcon icon = BY_ID[id - 1];
        return icon.id == id ? icon : null;
    }

    // MOVE goals are exclusive. Only the current icon owner may withdraw its signal.
    void set(Resident resident, boolean active) {
        if (active) {
            if (resident.workIconId() != id) resident.setWorkIconId(id);
        } else if (resident.workIconId() == id) {
            resident.setWorkIconId(0);
        }
    }

    void workshop(Resident resident, boolean active) {
        resident.setWorkerVisual(active);
        set(resident, active);
    }
}
