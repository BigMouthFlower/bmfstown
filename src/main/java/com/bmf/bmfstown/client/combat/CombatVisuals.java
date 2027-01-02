package com.bmf.bmfstown.client.combat;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.network.CombatCue;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.animation.AnimationDefinition;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.InteractionHand;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.entity.animation.json.AnimationLoader;
import net.neoforged.neoforge.common.ItemAbilities;

/** Client-thread visual facts only. No tick callback owns game rules or inventory. */
@EventBusSubscriber(modid=BmfTown.MOD_ID,value=Dist.CLIENT)
public final class CombatVisuals {
    private CombatVisuals(){}
    private static final Map<Resident,State> states=new WeakHashMap<>();
    private static final Map<String,List<ResourceLocation>> variants=new HashMap<>();
    private static final Map<String,Float> contact=new HashMap<>();
    private static final ResourceLocation GUARD=id("combat/guard"), READY=id("combat/melee_ready");
    private static ResourceLocation id(String p){return ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID,p);}
    private static final class State {
        final java.lang.ref.WeakReference<Resident> owner;
        State(Resident r){owner=new java.lang.ref.WeakReference<>(r);}
        long last=Long.MIN_VALUE; Boolean shieldOnRight; Clip act, react, outgoing; double blendStart; CombatCue.Kind planned; float guard, ready;
        boolean braced; float reactionWeight=1f, priorBraceWeight; Clip priorBrace;
        // Planar incoming force, captured in body-local coordinates on the confirmed damage cue.
        float forceSide, forceRear=1; boolean directed;
        double lastFrame=Double.NaN;
    }
    private enum Phase { PLAIN, PREPARE, SWING, CONTACT, REBOUND, EASE_OUT }
    private record Clip(ResourceLocation key,double start,float from,float anchor,float window,float speed,Phase phase,
                        boolean replace,boolean mirror,int priority,boolean sweep,boolean repeat) {
        static Clip plain(ResourceLocation key,double start,float speed,boolean replace,boolean mirror,int priority,boolean repeat) {
            return new Clip(key,start,0,0,0,speed,Phase.PLAIN,replace,mirror,priority,false,repeat);
        }
    }
    private static State state(Resident r,boolean create){
        State s=states.get(r);
        // Entity equality can reuse a network ID in a different world or after unload.
        if(s!=null&&s.owner.get()!=r){states.remove(r);s=null;}
        if(s==null&&create){s=new State(r);states.put(r,s);}
        return s;
    }
    @SubscribeEvent public static void reload(RegisterClientReloadListenersEvent event){
        event.registerReloadListener((ResourceManagerReloadListener)CombatVisuals::load);
    }
    private static void load(ResourceManager rm){
        states.clear();variants.clear();contact.clear();
        final String prefix="neoforge/animations/entity/combat/";
        rm.listResources("neoforge/animations/entity/combat",p->p.getNamespace().equals(BmfTown.MOD_ID)&&p.getPath().endsWith(".json")).keySet().stream().sorted().forEach(r->{
            String p=r.getPath().substring(prefix.length(),r.getPath().length()-5);
            int slash=p.indexOf('/');if(slash<=0)return;
            variants.computeIfAbsent(p.substring(0,slash),k->new ArrayList<>()).add(id("combat/"+p));
        });
        rm.getResource(id("combat/timings.json")).ifPresent(res->{
            try(var reader=res.openAsReader()){
                for(var e:JsonParser.parseReader(reader).getAsJsonObject().entrySet()){
                    float f=e.getValue().getAsFloat();if(Float.isFinite(f)&&f>=0)contact.put(e.getKey(),f);
                }
            }catch(Exception ex){LogUtils.getLogger().warn("Ignoring invalid combat contact timings",ex);}
        });
    }
    private static AnimationDefinition definition(ResourceLocation key){return AnimationLoader.INSTANCE.getAnimation(key);}
    /** Equipment sync may arrive after LivingEntity received its use flag. This reads only, never starts use. */
    public static net.minecraft.world.item.ItemStack activeItem(Resident r){
        var cached=r.getUseItem();
        return r.isUsingItem()&&cached.isEmpty()?r.getItemInHand(r.getUsedItemHand()):cached;
    }
    private static boolean shield(Resident r){
        return r.isUsingItem() && activeItem(r).canPerformAction(ItemAbilities.SHIELD_BLOCK);
    }
    private static boolean combatMount(Resident r){
        var vehicle=r.getVehicle();
        // KnightDogs.mount is a server-owned bond; render the actual synced rider, not a client guess at its owner.
        return vehicle instanceof net.minecraft.world.entity.animal.horse.AbstractHorse
                || vehicle instanceof net.minecraft.world.entity.animal.Wolf wolf && wolf.getFirstPassenger()==r;
    }
    private static boolean offPose(Resident r){
        return !r.isAlive()||r.isFallFlying()||r.isSleeping()||(r.isPassenger()&&!combatMount(r))||r.getSwimAmount(1)>0.08f||
            (r.isUsingItem() && switch(activeItem(r).getUseAnimation()){
                case EAT,DRINK -> true; default -> false;
            });
    }
    private static boolean mirrored(Resident r,boolean block){
        if(block){
            State s=state(r,false);
            boolean main=r.getMainHandItem().canPerformAction(ItemAbilities.SHIELD_BLOCK);
            boolean off=r.getOffhandItem().canPerformAction(ItemAbilities.SHIELD_BLOCK);
            if(shield(r)||main!=off){
                boolean usedMain=shield(r)?r.getUsedItemHand()==InteractionHand.MAIN_HAND:main;
                boolean right=(usedMain?r.getMainArm():r.getMainArm().getOpposite())==HumanoidArm.RIGHT;
                if(s!=null)s.shieldOnRight=right;
                return right;
            }
            // A confirmed break may already have removed the last shield on this client.
            if(s!=null&&s.shieldOnRight!=null)return s.shieldOnRight;
        }
        return r.getMainArm()==HumanoidArm.LEFT;
    }
    public static void accept(CombatCue cue){
        var level=Minecraft.getInstance().level;
        if(level==null||!(level.getEntity(cue.entityId()) instanceof Resident r)||!r.getUUID().equals(cue.uuid()))return;
        State s=state(r,true);
        if(cue.serial()<=s.last)return;
        s.last=cue.serial();
        var kind=cue.kind();
        if(kind==CombatCue.Kind.BISECTION){
            if(cue.hit()==null)return;
            var attacker=level.getEntity(cue.attackerId());
            net.minecraft.world.entity.LivingEntity source=attacker instanceof net.minecraft.world.entity.LivingEntity living?living:null;
            long seed=cue.serial()^r.getUUID().getLeastSignificantBits();
            CombatSeparation.bisect(r,source,cue.hit().action(),cue.hit().weapon(),
                    cue.healthLost()>0?cue.healthLost():Math.max(6f,cue.strength()*20f),seed,
                    new net.minecraft.world.phys.Vec3(cue.x(),cue.y(),cue.z()));
            return;
        }
        double now=clock(r);
        if(kind==CombatCue.Kind.CANCEL) { easeOut(s,now); return; }
        if(kind==CombatCue.Kind.REBOUND){
            // Server sends this immediately AFTER the matching melee action, only on a real shield block.
            Clip c=s.act;
            if(c!=null&&(c.phase==Phase.SWING||c.phase==Phase.CONTACT)&&Math.abs(now-c.start)<2)
                s.act=new Clip(c.key,c.start,c.from,c.anchor,c.window,c.speed,Phase.REBOUND,c.replace,c.mirror,0,false,false);
            return;
        }
        boolean preparing=kind==CombatCue.Kind.PREPARE;
        if(preparing){
            int k=(int)cue.x(); var kinds=CombatCue.Kind.values();
            if(k<0||k>=kinds.length||k!=cue.x()||!melee(kinds[k])||!Float.isFinite(cue.y())||cue.y()<=0)return;
            kind=kinds[k];
        }
        String name=kind.name().toLowerCase(Locale.ROOT);
        // Left/right in the cue are defender-relative. Mirroring a right-hand shield also swaps the side of the source.
        if((kind==CombatCue.Kind.BLOCK_LEFT||kind==CombatCue.Kind.BLOCK_RIGHT)&&mirrored(r,true))
            name=kind==CombatCue.Kind.BLOCK_LEFT?"block_right":"block_left";
        ResourceLocation key=id("combat/"+name);
        var options=variants.get(name);
        if(options!=null && !options.isEmpty()){
            int slot=Math.floorMod(melee(kind)?cue.variant():Long.hashCode(cue.serial()^r.getUUID().getLeastSignificantBits()),options.size()+1);
            if(slot!=0)key=options.get(slot-1);
        }
        int prio=switch(kind){
            case BREAK,DISABLE -> 3;
            case BLOCK_LEFT,BLOCK_RIGHT,BLOCK_LOW,HEAVY_HIT -> 2;
            case HIT,ARMOR -> 1; default -> 0;
        };
        boolean block=switch(kind){case BLOCK_LEFT,BLOCK_RIGHT,BLOCK_LOW,DISABLE,BREAK -> true;default -> false;};
        boolean ranged=kind==CombatCue.Kind.BOW||kind==CombatCue.Kind.CROSSBOW;
        boolean sweep=switch(kind){case SWORD_DIAGONAL,SWORD_HORIZONTAL,SWORD_HEAVY,SWORD_QUICK,THRUST -> true; default -> false;};
        if(melee(kind)){
            if(offPose(r)){cancel(r);return;}
            // The ready clip and the eventual swing are the same take (including resource-pack variants).
            boolean joined=!preparing&&s.planned==kind&&s.act!=null&&s.act.phase==Phase.PREPARE&&!expired(s.act,now);
            if(joined)key=s.act.key;
            String path=key.getPath().substring("combat/".length());
            float anchor=contact.getOrDefault(path,contact.getOrDefault(name,0f));
            if(anchor<=0||definition(key)==null)return;
            if(preparing){
                blendPrevious(s,now);
                s.planned=kind;
                // Do not squeeze the whole windup into the last tick of a late approach.
                float minWindup=Math.min(.060f,anchor*.35f);
                s.act=new Clip(key,now,0,anchor,Math.max(minWindup,cue.y()*.05f),1f,Phase.PREPARE,true,mirrored(r,false),0,false,false);
                return;
            }
            // First contact has no truthful prior intent. Preserve every frame of the take as a
            // continuous curve, with bounded visual lag rather than inventing an earlier strike.
            float from=joined?time(s.act,now):0f;
            float remaining=Math.max(0f,anchor-from);
            // A genuinely instant first hit is not knowable in advance. Compress, do not offset:
            // every authored time up to contact remains in the sampled interval. A late partial
            // intention needs only the outstanding fraction, never a second imposed minimum.
            float coldWindow=Mth.clamp(.062f+anchor*.050f,.068f,.092f);
            float window=coldWindow*remaining/anchor;
            if(!joined)blendPrevious(s,now);
            // Leave room for the next intent in an ordinary one-second attack cadence. Sample the
            // entire authored recovery rather than cutting it when the next heavy windup begins.
            float tail=Math.max(0,definition(key).lengthInSeconds()-anchor);
            float recoverySpeed=Math.max(cue.strength()>0?1f:1.22f,tail/Math.max(.28f,.49f-window-(cue.strength()>0?.030f:0f)));
            s.act=new Clip(key,now,from,anchor,window,recoverySpeed,cue.strength()>0?Phase.CONTACT:Phase.SWING,true,mirrored(r,false),0,sweep,false);
            s.planned=null;
        }else if(!offPose(r)){
            boolean brace=kind==CombatCue.Kind.BLOCK_LEFT||kind==CombatCue.Kind.BLOCK_RIGHT||kind==CombatCue.Kind.BLOCK_LOW;
            // Actual blocked damage sets the load; drawing a shield alone never creates a kick.
            float load=brace?Mth.clamp((cue.strength()-.42f)/.58f,0f,1f):1f;
            Clip c=Clip.plain(key,now,brace?Mth.lerp(load,1.22f,.95f):1f,!ranged&&(prio==0||block),mirrored(r,block),prio,false);
            if(prio==0){s.planned=null;s.act=c;}
            else if(s.react==null||s.react.priority<=prio||expired(s.react,now)){
                // Sample the outgoing impact where it really was. Fast successive blocks
                // must not pop the arm back to its neutral pose before taking the new load.
                Clip old=s.react;
                if(brace && s.braced && old!=null && !expired(old,now)){
                    s.priorBrace=new Clip(old.key,now,time(old,now),0,.11f,1f,Phase.EASE_OUT,
                            old.replace,old.mirror,old.priority,false,false);
                    s.priorBraceWeight=s.reactionWeight;
                }else s.priorBrace=null;
                s.braced=brace;
                s.reactionWeight=brace?Mth.lerp(smooth(load),.58f,1f):1f;
                s.react=c;
                s.directed=kind==CombatCue.Kind.HIT||kind==CombatCue.Kind.HEAVY_HIT||kind==CombatCue.Kind.ARMOR;
                if(s.directed){
                    float length=Mth.sqrt(cue.x()*cue.x()+cue.z()*cue.z());
                    if(length>.05f){
                        float a=r.yBodyRot*Mth.DEG_TO_RAD, ca=Mth.cos(a),sa=Mth.sin(a);
                        s.forceSide=(ca*cue.x()+sa*cue.z())/length;
                        s.forceRear=(sa*cue.x()-ca*cue.z())/length;
                    }else{s.forceSide=0;s.forceRear=1;}
                }
            }
        }
        CombatEffects.accept(r,cue);
    }
    /** Local follow-through for an accepted separation. Never inject a second gameplay or hit cue. */
    static void recoil(Resident r,net.minecraft.world.phys.Vec3 incoming,net.minecraft.world.phys.Vec3 cut,float damage){
        if(offPose(r))return;
        ResourceLocation key=id("combat/heavy_hit");
        if(definition(key)==null)return;
        State s=state(r,true);
        double now=clock(r);
        if(s.react!=null&&!expired(s.react,now)&&s.react.priority>2)return;
        // Retain the real start of a fresh stagger when both visual events arrive together.
        double start=s.directed&&s.react!=null&&now>=s.react.start&&now-s.react.start<1.5?s.react.start:now;
        var impulse=incoming.normalize().scale(.78).add(cut.normalize().scale(.48));
        float yaw=r.yBodyRot*Mth.DEG_TO_RAD,ca=Mth.cos(yaw),sa=Mth.sin(yaw);
        double n=impulse.horizontalDistance();
        s.forceSide=n>.04?(float)((ca*impulse.x+sa*impulse.z)/n):0;
        s.forceRear=n>.04?(float)((sa*impulse.x-ca*impulse.z)/n):1;
        s.braced=false;s.priorBrace=null;s.directed=true;
        s.reactionWeight=.78f+.22f*damage/(damage+4f);
        s.react=Clip.plain(key,start,.95f,false,s.forceSide<0,2,false);
    }
    private static boolean melee(CombatCue.Kind k){
        return switch(k){case SWORD_DIAGONAL,SWORD_HORIZONTAL,SWORD_HEAVY,SWORD_QUICK,THRUST,AXE,MACE->true;default->false;};
    }
    private static void blendPrevious(State s,double now){
        if(s.act!=null&&!expired(s.act,now)){
            s.outgoing=s.act;s.blendStart=now;
        }
    }
    private static void easeOut(State s,double now){
        if(s.act!=null&&s.act.phase==Phase.PREPARE){
            Clip c=s.act;
            s.act=new Clip(c.key,now,time(c,now),c.anchor,.12f,1f,Phase.EASE_OUT,c.replace,c.mirror,0,false,false);
        }
        s.planned=null;
    }
    public static boolean ownsMelee(Resident r){
        State s=state(r,false);
        return s!=null&&s.act!=null&&s.act.phase!=Phase.PLAIN&&!offPose(r)&&!expired(s.act,clock(r));
    }
    /** Cosmetic clip start, usable by other client presentation systems. No cue or FX are synthesized. */
    public static boolean play(Resident r,ResourceLocation key,float speed){
        if(!Float.isFinite(speed)||speed<=0||definition(key)==null||offPose(r))return false;
        State s=state(r,true);s.planned=null;s.act=Clip.plain(key,clock(r),speed,true,mirrored(r,false),0,definition(key).looping());
        return true;
    }
    public static void cancel(Resident r){
        State s=state(r,false);if(s!=null){s.act=s.react=s.outgoing=s.priorBrace=null;s.braced=false;s.reactionWeight=1f;s.planned=null;s.guard=s.ready=0;s.lastFrame=Double.NaN;}
    }
    public static boolean sweeping(Resident r){
        State s=state(r,false);return s!=null&&s.act!=null&&s.act.sweep&&!expired(s.act,r.tickCount);
    }
    private static double clock(Resident r){return (double)r.tickCount+Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(!r.level().tickRateManager().isEntityFrozen(r));}
    private static float time(Clip c,double now){
        float elapsed=(float)(Math.max(0,now-c.start)*.05);
        return switch(c.phase){
            case PLAIN -> elapsed*c.speed;
            // Hold immediately short of contact if the business callback has not yet arrived.
            case PREPARE -> Math.min(1f,elapsed/c.window)*Math.max(0,c.anchor-Math.min(.032f,c.anchor*.12f));
            case EASE_OUT -> c.from;
            case SWING,CONTACT,REBOUND -> {
                if(elapsed<c.window) yield Mth.lerp(elapsed/c.window,c.from,c.anchor);
                float since=elapsed-c.window;
                if(c.phase==Phase.REBOUND){
                    // A stopped blade never continues through the shield. Briefly seat it on the
                    // contact key, then sample the same arc backwards and blend into guard.
                    float release=Mth.clamp((since-.048f)/.125f,0,1);
                    yield c.anchor-Math.min(.133f,c.anchor*.37f)*smooth(release);
                }
                yield c.anchor+Math.max(0,since-(c.phase==Phase.CONTACT?.030f:0f))*c.speed;
            }
        };
    }
    private static boolean expired(Clip c,double now){
        if(c.phase==Phase.REBOUND) return (now-c.start)*.05>=c.window+.36f;
        if(c.phase==Phase.EASE_OUT) return (now-c.start)*.05>=c.window;
        var d=definition(c.key);return d==null||(!c.repeat&&time(c,now)>=d.lengthInSeconds());
    }
    private static float smooth(float x){x=Mth.clamp(x,0f,1f);return x*x*(3-2*x);}
    private static boolean sample(HumanoidRig rig,Clip c,double now,int arm,float influence,float mix){
        var d=definition(c.key);if(d==null||expired(c,now))return false;
        float t=time(c,now),remain=c.repeat?Float.POSITIVE_INFINITY:d.lengthInSeconds()-t;if(remain<=0||d.lengthInSeconds()<=0)return false;
        float w=smooth(t/.045f)*smooth(remain/.075f);
        if(c.phase==Phase.REBOUND)w*=1f-smooth((float)(((now-c.start)*.05-c.window-.13)/.23));
        if(c.phase==Phase.EASE_OUT)w*=1f-smooth((float)((now-c.start)*.05/c.window));
        rig.apply(d,(long)(t*1000),w*mix,c.mirror,c.replace,arm,influence);
        return true;
    }
    public static void pose(Resident r,HumanoidRig rig){
        State s=state(r,false);
        if(offPose(r)){if(s!=null)cancel(r);return;}
        rig.upperBodyOnSaddle(r.isPassenger());
        boolean guarding=shield(r);
        var held=r.getMainHandItem();
        boolean ready=r.isAggressive()&&!r.isUsingItem()&&!r.isWorkerVisual()&&!r.isScholarVisual()
            &&(held.is(net.minecraft.tags.ItemTags.SWORDS)||held.is(net.minecraft.tags.ItemTags.AXES)||held.is(net.minecraft.world.item.Items.MACE));
        if(s==null){if(!guarding&&!ready)return;s=state(r,true);}
        double now=clock(r);
        float dt=Double.isNaN(s.lastFrame)?1f:(float)Mth.clamp(now-s.lastFrame,0,5);
        s.lastFrame=now;s.guard=Mth.clamp(s.guard+(guarding?dt:-dt)/3f,0,1);
        s.ready=Mth.clamp(s.ready+(ready?dt:-dt)/4f,0,1);
        if(s.ready>0&&!guarding){
            var g=definition(READY);
            if(g!=null && g.lengthInSeconds()>0)rig.apply(g,(long)(now*50),smooth(s.ready),mirrored(r,false),true);
        }
        if(s.guard>0){
            var g=definition(GUARD);
            if(g!=null && g.lengthInSeconds()>0)rig.apply(g,(long)(now*50),smooth(s.guard),mirrored(r,true),true);
        }
        // A stopped server goal normally sends CANCEL. A delayed/missing lifecycle cue must never
        // leave a pose locked indefinitely. Start fading instead of jumping to the idle pose.
        if(s.act!=null&&s.act.phase==Phase.PREPARE&&(now-s.act.start)*.05>s.act.window+.25f)easeOut(s,now);
        int weaponArm=r.getMainArm()==HumanoidArm.RIGHT?2:3;
        int shieldArm=guarding?(r.getUsedItemHand()==InteractionHand.MAIN_HAND?weaponArm:weaponArm^1):-1;
        boolean isMelee=s.act!=null&&s.act.phase!=Phase.PLAIN;
        float mix=1f;
        if(s.outgoing!=null){
            mix=smooth((float)((now-s.blendStart)*.05/.09));
            if(mix>=1||!sample(rig,s.outgoing,now,shieldArm,0f,1f-mix)){s.outgoing=null;mix=1f;}
        }
        if(s.act!=null&&!sample(rig,s.act,now,isMelee?shieldArm:-1,0f,mix))s.act=null;
        // A concurrent block or stagger belongs to the shield and torso; keep the sword trajectory readable.
        if(s.react!=null){
            if(s.priorBrace!=null&&!sample(rig,s.priorBrace,now,isMelee&&s.act!=null?weaponArm:-1,.20f,s.priorBraceWeight))
                s.priorBrace=null;
            float originalPitch=rig.torsoPitch(),originalRoll=rig.torsoRoll();
            if(!sample(rig,s.react,now,isMelee&&s.act!=null?weaponArm:-1,.20f,s.reactionWeight))s.react=null;
            else if(s.directed){
                // Reorient this reaction's lean only; never rotate the walk/attack beneath it.
                // Model +X is the resident's left, -Z the front. The source take assumes a frontal blow.
                float dp=rig.torsoPitch()-originalPitch, dr=rig.torsoRoll()-originalRoll;
                rig.impactLean(dp*(s.forceRear-1f)+dr*s.forceSide,
                               dr*(s.forceRear-1f)-dp*s.forceSide,0);
            }
        }
    }
}