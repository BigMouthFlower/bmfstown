package com.bmf.bmfstown.config;
import net.neoforged.neoforge.common.ModConfigSpec;
/** Per-client reservation for overlays such as minimaps which expose no layout coordinates. */
public final class RaidHudConfig {
    private static final ModConfigSpec.Builder B=new ModConfigSpec.Builder();
    public static final ModConfigSpec.BooleanValue LEFT=B.comment("Place the raid panel on the left instead of the right (for minimaps).").define("raidHud.left",false);
    public static final ModConfigSpec.IntValue TOP=B.comment("Extra top margin for other HUDs, in GUI pixels.").defineInRange("raidHud.topMargin",0,0,256);
    public static final ModConfigSpec SPEC=B.build();
    private RaidHudConfig(){}
}
