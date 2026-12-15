package com.bmf.bmfstown.entity;

import net.minecraft.server.level.ServerLevel;

/** An optional visual projection of an existing outcome. Never starts speech, a gesture or a memory. */
public enum LifeEmote {
    ADMIRE(1), AGREE(2), PUZZLED(3), DISPLEASED(4), THINK(5);

    private static final int VISIBLE_TICKS = 48;
    private static final int COOLDOWN = 120;
    private static final LifeEmote[] BY_ID = values();
    private final int id;

    LifeEmote(int id) {
        this.id = id;
    }

    public void show(Resident resident) {
        if (!(resident.level() instanceof ServerLevel level) || !resident.isAlive() || resident.isRemoved()
                || resident.isSleeping() || resident.hurtTime > 0 || resident.isOnFire()
                || resident.getTarget() != null || resident.workIconId() != 0 || resident.isScholarVisual()) return;
        long now = level.getGameTime();
        if (resident.lifeAttentionUntil() > now) return;
        long previous = resident.lifeEmote();
        long age = now - (previous >>> 8);
        if (previous != 0 && age >= 0 && age < ((previous & 255) == id ? COOLDOWN : 60)) return;
        // One transient synced value, no countdown packets; the stamp also enforces the cooldown.
        resident.setLifeEmote((now << 8) | id);
        if (this == DISPLEASED && resident.getLeisureGoal() != null)
            resident.getLeisureGoal().noticeDistress(level);
    }

    public static LifeEmote visible(long stamp, long now) {
        long age = now - (stamp >>> 8);
        int id = (int) (stamp & 255);
        if (age < 0 || age >= VISIBLE_TICKS || id < 1 || id > BY_ID.length) return null;
        LifeEmote emote = BY_ID[id - 1];
        return emote.id == id ? emote : null;
    }
}
