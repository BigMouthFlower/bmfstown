package com.bmf.bmfstown.client.combat;

/** Allocates a per-world-tick visual allowance shared by all observed combatants. */
final class ParticleQuota {
    private long tick = Long.MIN_VALUE;
    private int used;
    void reset(){tick=Long.MIN_VALUE;used=0;}
    int reserve(long now,int base,double intensity,int detail,int cap) {
        if(tick!=now){tick=now;used=0;}
        int budget=cap*detail/2;
        int n=Math.min(Math.max(0,budget-used),(int)Math.round(base*intensity*detail/2));
        used+=n;
        return n;
    }
}