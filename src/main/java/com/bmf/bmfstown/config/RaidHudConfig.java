package com.bmf.bmfstown.config;
import net.neoforged.neoforge.common.ModConfigSpec;
/** Per-client display preferences; never affect simulation or other players. */
public final class RaidHudConfig {
    private static final ModConfigSpec.Builder B=new ModConfigSpec.Builder();
    public static final ModConfigSpec.BooleanValue LEFT=B.comment("Place the raid panel on the left instead of the right (for minimaps).").define("raidHud.left",false);
    public static final ModConfigSpec.IntValue TOP=B.comment("Extra top margin for other HUDs, in GUI pixels.").defineInRange("raidHud.topMargin",0,0,256);
    public static final ModConfigSpec.BooleanValue BLOOD=B.comment("Show stylized blood from combat on this client.").define("combat.blood",true);
    public static final ModConfigSpec.DoubleValue INTENSITY=B.comment("Combat visual-effects intensity. Zero turns off added trails, chips and particles, not poses.").defineInRange("combat.intensity",1.0,0.0,2.0);
    public static final ModConfigSpec.IntValue PARTICLE_BUDGET=B.comment("Maximum number of added combat particles per client tick, shared by all residents.").defineInRange("combat.particleBudget",48,0,192);
    public enum BloodMode { OFF, REDUCED, FULL }
    public static final ModConfigSpec.EnumValue<BloodMode> BLOOD_MODE=B.comment("Blood density (local); combat.blood=false continues to override this setting.").defineEnum("combat.bloodMode",BloodMode.FULL);
    public static final ModConfigSpec.IntValue BLOOD_LIMIT=B.comment("Maximum live cosmetic blood particles.").defineInRange("combat.liveBloodLimit",500,0,1024);
    public static final ModConfigSpec.BooleanValue DECALS=B.comment("Draw local blood stains on supporting surfaces.").define("combat.groundStains",true);
    public static final ModConfigSpec.IntValue DECAL_TICKS=B.comment("Maximum lifetime of a ground stain, in game ticks.").defineInRange("combat.stainLifetimeTicks",24000,1,24000);
    public static final ModConfigSpec.IntValue BLEED_TICKS=B.comment("Duration of cosmetic bleeding at an explicitly separated joint.").defineInRange("combat.woundTicks",200,1,400);
    public static BloodMode bloodMode(){return BLOOD.get()?BLOOD_MODE.get():BloodMode.OFF;}
    public static boolean bloodEnabled(){return bloodMode()!=BloodMode.OFF;}
    public static final ModConfigSpec SPEC=B.build();
    private RaidHudConfig(){}
}
