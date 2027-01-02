package com.bmf.bmfstown.client.combat;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.client.combat.physics.CombatBodies;
import com.bmf.bmfstown.config.RaidHudConfig;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.network.CombatCue;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.TextureSheetParticle;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;



/** Local presentation of already-confirmed outcomes. Does not produce damage, items or audio events. */
@EventBusSubscriber(modid=BmfTown.MOD_ID,value=Dist.CLIENT)
public final class CombatEffects {
    private static final EquipmentSlot[] ARMOR={EquipmentSlot.HEAD,EquipmentSlot.CHEST,EquipmentSlot.LEGS,EquipmentSlot.FEET};
    private static ClientLevel world;
    private static final ParticleQuota quota=new ParticleQuota();
    private CombatEffects(){}

    private static void bind(ClientLevel level) {
        if(world!=level){
            CombatBlood.clear(); BladeRibbon.clear();
            world=level;quota.reset();
        }
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut e){bind(null);}
    private static boolean visible(ClientLevel level,Vec3 point) {
        var mc=Minecraft.getInstance();
        return level!=null && level==mc.level && mc.getCameraEntity()!=null
            && mc.getCameraEntity().distanceToSqr(point)<64*64
            && level.hasChunkAt(net.minecraft.core.BlockPos.containing(point));
    }
    static boolean shown(){return RaidHudConfig.INTENSITY.get()>0 && Minecraft.getInstance().options.particles().get()!=net.minecraft.client.ParticleStatus.MINIMAL;}
    private static float power(float n){return Float.isFinite(n)?Mth.clamp(n,0,1):0;}
    static boolean usable(ClientLevel level,Vec3 at){return shown() && finite(at) && visible(level,at);}
    private static boolean finite(Vec3 v){return v!=null && Double.isFinite(v.x)&&Double.isFinite(v.y)&&Double.isFinite(v.z);}
    static int count(ClientLevel level,int normal){
        bind(level);
        var settings=Minecraft.getInstance().options.particles().get();
        int factor=settings==net.minecraft.client.ParticleStatus.MINIMAL?0:settings==net.minecraft.client.ParticleStatus.DECREASED?1:2;
        return quota.reserve(level.getGameTime(),normal,RaidHudConfig.INTENSITY.get(),factor,RaidHudConfig.PARTICLE_BUDGET.get());
    }

    public static void accept(Resident r,CombatCue cue){
        if(!(r.level() instanceof ClientLevel level)||r.isInvisible()||!usable(level,r.position())) return;
        bind(level);
        var normal=new Vec3(cue.x(),cue.y(),cue.z());
        var view=r.getViewVector(1);
        if(!finite(normal)||normal.lengthSqr()<.0001) normal=view;
        normal=normal.normalize();
        float power=power(cue.strength());
        // Non-injury cues may have no anatomical contact.
        Vec3 center=r.position().add(0,r.getBbHeight()*.62,0);
        Vec3 face=center.add(view.x*.36,0,view.z*.36);
        switch(cue.kind()){
            case SWORD_DIAGONAL,SWORD_HORIZONTAL,SWORD_HEAVY,SWORD_QUICK,THRUST -> {
                if(vanillaSword(r.getMainHandItem())) BladeRibbon.start(r,level.getGameTime());
            }
            case HIT,HEAVY_HIT -> CombatBlood.injury(r,cue,normal,false);
            case ARMOR -> {
                boolean covered=cue.hit()==null || cue.hit().protectedPart();
                CombatBlood.injury(r,cue,normal,covered);
                if(covered) {
                    var part=CombatBlood.segment(cue);
                    Vec3 site=CombatSeparation.anchor(r,part,CombatBlood.offset(part));
                    sparks(level,site==null ? center : site,normal,cue.hit()==null ? 5 : 4,true);
                }
            }
            case BLOCK_LEFT,BLOCK_RIGHT,BLOCK_LOW -> sparks(level,face,normal,2,false);
            case BREAK -> CombatBodies.shieldChips(level,face,normal,power,cue.serial()^r.getUUID().getLeastSignificantBits());
            default -> {} // A miss, disabled shield, and a draw/release are not impact evidence.
        }
    }
    private static boolean vanillaSword(ItemStack stack){
        var i=stack.getItem();
        return i==Items.WOODEN_SWORD||i==Items.STONE_SWORD||i==Items.IRON_SWORD||i==Items.GOLDEN_SWORD||i==Items.DIAMOND_SWORD||i==Items.NETHERITE_SWORD;
    }
    private static boolean allWornHardArmor(Resident r){
        boolean hard=false;
        for(var slot:ARMOR){
            var stack=r.getItemBySlot(slot);if(stack.isEmpty())continue;
            if(!(stack.getItem() instanceof ArmorItem a))return false;
            var mat=a.getMaterial();
            if(!mat.equals(ArmorMaterials.IRON)&&!mat.equals(ArmorMaterials.CHAIN)&&!mat.equals(ArmorMaterials.GOLD)&&!mat.equals(ArmorMaterials.NETHERITE)&&!mat.equals(ArmorMaterials.DIAMOND))return false;
            hard=true;
        }
        return hard;
    }
    public static void hand(Resident r,Vec3 grip,Vec3 tip){
        if(!(r.level() instanceof ClientLevel l)||l!=world||!BladeRibbon.active(r)||!shown()||!finite(grip)||!finite(tip)||r.isInvisible()||!vanillaSword(r.getMainHandItem()))return;
        BladeRibbon.hand(r,grip,tip);
    }
    /** Compatibility for explicitly supplied cosmetic sites (never an inference of a lasting wound). */
    public static void cut(Resident r,Vec3 bodyOffset,Vec3 bodyDirection,float strength,int ticks){
        CombatBlood.legacyCut(r,bodyOffset,bodyDirection,strength,ticks);
    }
    public static void bloodTrail(ClientLevel l,Vec3 previous,Vec3 current,float strength){
        CombatBlood.trace().step(l,previous,current,strength);
    }
    public static void bloodImpact(ClientLevel l,Vec3 contact,Vec3 normal,float strength){
        CombatBlood.trace().impact(l,contact,normal,strength);
    }
    private static void sparks(ClientLevel level,Vec3 at,Vec3 normal,int base,boolean armor){
        for(int i=0,n=count(level,base);i<n;i++){
            var rng=level.random;
            Vec3 v=normal.scale(.075).add((rng.nextDouble()-.5)*.19,.035+rng.nextDouble()*.075,(rng.nextDouble()-.5)*.19);
            Minecraft.getInstance().particleEngine.add(new Glint(level,at,v,armor));
        }
    }
    @SubscribeEvent public static void tick(ClientTickEvent.Post event){
        var mc=Minecraft.getInstance();bind(mc.level);
        if(world==null||mc.isPaused())return;
        BladeRibbon.tick(world.getGameTime());
        CombatBlood.tick(world);
    }
    /** Small chips of reflected light; not the vanilla critical-hit indicator. */
    private static final class Glint extends TextureSheetParticle {
        Glint(ClientLevel level,Vec3 p,Vec3 v,boolean armor){
            super(level,p.x,p.y,p.z);
            setSprite(Minecraft.getInstance().getBlockRenderer().getBlockModelShaper().getParticleIcon(Blocks.WHITE_CONCRETE.defaultBlockState()));
            setColor(1f,armor?.79f:.91f,armor?.38f:.72f);
            xd=v.x;yd=v.y;zd=v.z;quadSize=.014f+.012f*random.nextFloat();setSize(.02f,.02f);
            lifetime=3+random.nextInt(4);gravity=.57f;friction=.83f;hasPhysics=true;
        }
        @Override public int getLightColor(float t){return age<2?0xf000f0:super.getLightColor(t);}
        @Override public float getQuadSize(float t){return quadSize*(1f-.65f*((age+t)/lifetime));}
        @Override public ParticleRenderType getRenderType(){return ParticleRenderType.TERRAIN_SHEET;}
    }
}
