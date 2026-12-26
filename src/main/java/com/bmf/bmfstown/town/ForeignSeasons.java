package com.bmf.bmfstown.town;

final class ForeignSeasons {
    private static final long QUARTER_MONTHS = 3L;

    private ForeignSeasons() {
    }

    static boolean boundary(long month) {
        return Math.floorMod(month, QUARTER_MONTHS) == 0L;
    }

    static long next(long cursor, long target, int budget) {
        if (budget <= 0 || cursor >= target) {
            return cursor;
        }

        long toBoundary = QUARTER_MONTHS - Math.floorMod(cursor, QUARTER_MONTHS);
        long step = Math.min((long) budget, toBoundary);
        if (cursor > Long.MAX_VALUE - step) {
            return target;
        }
        long advanced = cursor + step;
        return advanced >= target ? target : advanced;
    }
}
