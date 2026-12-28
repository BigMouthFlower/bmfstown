package com.bmf.bmfstown.config;

/** Common walking baseline. Residents select urgency explicitly; the two legacy speeds
 * remain readable for non-resident entities and older callers. */
public final class Speeds {
    private Speeds() {}
    public static double normal() { return Config.STROLL_SPEED.get(); }
    public static double hurry() { return Config.RETURN_HOME_SPEED.get(); }
    public static double follow() { return Config.WARRIOR_FOLLOW_SPEED.get(); }
}
