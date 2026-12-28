package com.bmf.bmfstown.town;

/** Pure decisions shared by the daily journey scheduler and deterministic balance replay. */
final class JourneyRules {
    private JourneyRules() {}
    static int chancePerThousand(boolean tavern, boolean library, boolean tutor, int rank) {
        return (tavern ? 10 : 0) + (library ? 20 : 0) + (tutor ? 20 : 0)
                + switch (rank) { case 1 -> 10; case 2 -> 15; case 3 -> 20; case 4 -> 30; case 5 -> 40; default -> 0; };
    }
    // Never buy a petition by producing a book. One draw, in the final day of an actual stay.
    static int petitionPerTenThousand(int visits, long presentTicks, int hostRank, int homeRank,
                                      boolean leader, boolean solePractitioner, int otherNotables, boolean legendary) {
        if (visits < 4 || presentTicks < 24L*24000 || hostRank < 3 || hostRank <= homeRank
                || leader || otherNotables < 2 || solePractitioner) return 0;
        int weight = hostRank == 5 ? 30 : hostRank == 4 ? 18 : 8;
        return Math.max(1, weight / (legendary ? 3 : 1) / (homeRank >= 2 ? 2 : 1));
    }
}