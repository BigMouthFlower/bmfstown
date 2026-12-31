package com.bmf.bmfstown.eerie;

/** Fractional entity time: a skipped world tick adds credit, never a backlog of unpaid work. */
public final class PreviewStepClock {
    private double fraction;
    private long last = Long.MIN_VALUE;
    private boolean advanced;

    public PreviewStepClock() {}

    PreviewStepClock(double initialFraction) { fraction = initialFraction; }

    public double fraction() { return fraction; }

    public boolean advance(long gameTime, double rate) {
        if (last == gameTime) return advanced;
        if (gameTime < last || (last != Long.MIN_VALUE && gameTime - last > 1)) fraction = 0;
        last = gameTime;
        if (rate >= 1 || !(rate >= 0)) {
            fraction = 0;
            return advanced = true;
        }
        if (rate == 0) return advanced = false;
        fraction += rate;
        if (fraction + 1e-10 < 1) return advanced = false;
        fraction = Math.max(0, fraction - 1);
        return advanced = true;
    }
}