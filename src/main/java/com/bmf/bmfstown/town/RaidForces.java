package com.bmf.bmfstown.town;

/** Ordinary residents come from the real roster. Paid companies do not fill vacancies. */
record RaidForces(int natives, int hired) {
    static RaidForces plan(int scale, int population, int available, int healthyPopulation) {
        if (population <= 0) return new RaidForces(0, 0);
        int s = Math.clamp(scale, 0, 2);
        int eligible = Math.clamp(available, 0, population);
        int rate = 20 + 5 * s;
        int minimum = Math.max(1, healthyPopulation);
        int ready = Math.min(population, minimum);
        int ordinary = (int)((eligible * (long)rate * ready + 50L * minimum) / (100L * minimum));
        int contracts = 1 + s + (int)((long)population * (s + 2) * ready / (40L * minimum));
        return new RaidForces(Math.min(ordinary, eligible), contracts);
    }
    int total(boolean leader) { return natives + hired + (leader ? 1 : 0); }
    static int battleTicks(int joined) { return (joined <= 5 ? 6 : joined <= 12 ? 8 : 10) * 1200; }
}
