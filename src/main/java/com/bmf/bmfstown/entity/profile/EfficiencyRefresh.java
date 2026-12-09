package com.bmf.bmfstown.entity.profile;

/** Per-menu evaluation gate. This does not retain or write resident data. */
public final class EfficiencyRefresh {
    private static final long PASSIVE_INTERVAL = 10;
    private long lastTick = Long.MIN_VALUE;
    private boolean pending;

    public boolean shouldEvaluate(long tick, boolean interactive) {
        pending |= interactive;
        if (tick == lastTick) return false;
        if (!pending && lastTick != Long.MIN_VALUE && tick > lastTick && tick - lastTick < PASSIVE_INTERVAL) {
            return false;
        }
        lastTick = tick;
        pending = false;
        return true;
    }
}
