package com.bmf.bmfstown.town;

/** Ordinary residents come from the real roster. Paid companies do not fill vacancies. */
record RaidForces(int natives, int hired) {
    private static final int[] ORDINARY_LIMITS = {1, 2, 4, 6, 9};

    static RaidForces plan(int population, int available) {
        if (population <= 0) return new RaidForces(0, 0);
        int band = ForeignPopulation.band(population);
        int eligible = Math.clamp(available, 0, population);
        int ordinary = Math.min(ORDINARY_LIMITS[band], Math.ceilDiv(eligible, 12));
        // Each current population band unlocks one more role in the existing contract order.
        return new RaidForces(ordinary, band + 1);
    }
    int total(boolean leader) { return natives + hired + (leader ? 1 : 0); }
    static int battleTicks(int joined) { return (joined <= 5 ? 6 : joined <= 12 ? 8 : 10) * 1200; }
}
