package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.profile.TraitType;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import java.lang.ref.WeakReference;
import java.util.*;

/** Transient presentation only. No order, item, inventory or experience is ever
 * modified here. A lid animation is not a container session or a trapped-chest signal. */
@EventBusSubscriber(modid=BmfTown.MOD_ID)
public final class CompulsiveChecks {
    private CompulsiveChecks(){}
    private record Half(BlockPos pos, WeakReference<BlockEntity> original) {}
    private record Viewer(UUID resident, boolean extra) {}
    private static final class Lid {
        final Half[] halves;
        Lid(Half[] halves) { this.halves=halves; }
    }
    private static final Map<Resident,Lid> NORMAL = new WeakHashMap<>(), EXTRA = new WeakHashMap<>();
    private static final Map<ServerLevel,Map<BlockPos,Set<Viewer>>> HANDS = new WeakHashMap<>();
    private enum Stage { BOX, BOX_CLOSE, DOOR_CLOSE, DOOR_OPEN }
    private static final class Check {
        final BlockPos p;
        final BlockState initial;
        final WeakReference<BlockEntity> original;
        int wait, repeats, doorRetries; boolean mayReturn,triedReturn; long expires;
        Stage stage;
        Check(ServerLevel level, BlockPos p, Stage stage, int delay, int repeats) {
            this.p=p.immutable(); initial=level.getBlockState(p); original=new WeakReference<>(level.getBlockEntity(p));
            this.stage=stage; this.wait=delay; this.repeats=repeats; this.expires=level.getGameTime()+delay+70; this.mayReturn=(repeats>0 && level.random.nextInt(3)==0);
        }
    }
    private static final Map<Resident,Check> PENDING=new WeakHashMap<>();

    static boolean applies(Resident r) {return r.getTraitState().hasTrait(TraitType.OBSESSIVE);}
    private static boolean calm(Resident r) {
        return r.isAlive() && !r.isRemoved() && !r.isNoAi() && !r.isPassenger() && !r.isSleeping()
                && !r.isInWaterOrBubble() && !r.isInLava() && !r.isOnFire() && r.hurtTime==0
                && !r.isUnderThreat() && !r.isShelterHazardEscaping();
    }
    private static Half half(ServerLevel l, BlockPos p) {
        return new Half(p.immutable(),new WeakReference<>(l.getBlockEntity(p)));
    }
    private static Lid halves(ServerLevel l, BlockPos p) {
        BlockState s=l.getBlockState(p);
        if (!(s.getBlock() instanceof ChestBlock) || !(l.getBlockEntity(p) instanceof ChestBlockEntity)) return null;
        if(s.getValue(ChestBlock.TYPE)!=ChestType.SINGLE) {
            var n=p.relative(ChestBlock.getConnectedDirection(s));
            if(l.hasChunkAt(n)){
                var t=l.getBlockState(n);
                if(t.is(s.getBlock()) && t.getValue(ChestBlock.TYPE)!=ChestType.SINGLE
                        && n.relative(ChestBlock.getConnectedDirection(t)).equals(p)
                        && l.getBlockEntity(n) instanceof ChestBlockEntity)
                    return new Lid(new Half[]{half(l,p),half(l,n)});
            }
        }
        return new Lid(new Half[]{half(l,p)});
    }
    private static void finishLid(Resident r, ServerLevel l, boolean extra) {
        Lid was=(extra?EXTRA:NORMAL).remove(r); if(was==null)return;
        var viewers=HANDS.get(l); if(viewers==null)return;
        Viewer key=new Viewer(r.getUUID(),extra); boolean sounded=false;
        for(var h:was.halves) {
            var at=viewers.get(h.pos); if(at==null || !at.remove(key))continue;
            if(at.isEmpty())viewers.remove(h.pos);
            if(!l.hasChunkAt(h.pos) || h.original.get()==null || l.getBlockEntity(h.pos)!=h.original.get())continue;
            int players=ChestBlockEntity.getOpenCount(l,h.pos);
            int open=Math.max(players,at.isEmpty()?0:1);
            l.blockEvent(h.pos,l.getBlockState(h.pos).getBlock(),1,open);
            if(open==0 && !sounded){sound(l,h.pos,false);sounded=true;}
        }
        if(viewers.isEmpty())HANDS.remove(l);
    }
    private static boolean beginLid(Resident r,ServerLevel l,BlockPos p,boolean extra) {
        var lid=halves(l,p); if(lid==null)return false;
        var mine=extra?EXTRA:NORMAL;
        if(mine.containsKey(r)) finishLid(r,l,extra);
        var area=HANDS.computeIfAbsent(l,k->new HashMap<>());
        var key=new Viewer(r.getUUID(),extra); boolean sounded=false;
        for(var h:lid.halves) {
            var at=area.computeIfAbsent(h.pos,k->new HashSet<>());
            int players=ChestBlockEntity.getOpenCount(l,h.pos);
            if(at.isEmpty() && players==0 && !sounded){sound(l,h.pos,true);sounded=true;}
            at.add(key); l.blockEvent(h.pos,l.getBlockState(h.pos).getBlock(),1,Math.max(players,1));
        }
        mine.put(r,lid); return true;
    }
    private static void sound(ServerLevel l,BlockPos p,boolean open){
        l.playSound(null,p,open?SoundEvents.CHEST_OPEN:SoundEvents.CHEST_CLOSE,SoundSource.BLOCKS,0.5F,0.95F);
    }
    /** Called by the shared ordinary container animation. For non-chests defer to its original behaviour. */
    public static boolean chestFx(Resident r,ServerLevel l,BlockPos p,boolean open) {
        if(!open) {
            var current=NORMAL.get(r);
            if(current!=null && Arrays.stream(current.halves).anyMatch(h->h.pos.equals(p))) {
                finishLid(r,l,false);return true;
            }
        }
        if(!(l.getBlockState(p).getBlock() instanceof ChestBlock))return false;
        if(open) beginLid(r,l,p,false);
        return true;
    }
    /** Genuine deposit/withdrawal sites call this after success, never from a lid event. */
    public static void noteContainer(Resident r,ServerLevel l,BlockPos p,int closeDelay) {
        if(p==null || !applies(r) || !calm(r) || !l.hasChunkAt(p) || !(l.getBlockEntity(p) instanceof ChestBlockEntity)
                || r.getRandom().nextFloat()>=0.35F)return;
        if(PENDING.containsKey(r))return;
        PENDING.put(r,new Check(l,p,Stage.BOX,Math.max(1,closeDelay)+6+r.getRandom().nextInt(5),1+r.getRandom().nextInt(2)));
    }
    public static void noteContainer(Resident r,ServerLevel l,BlockPos p){noteContainer(r,l,p,0);}
    static void afterDoorPass(Resident r,ServerLevel l,BlockPos p) {
        if(!l.hasChunkAt(p))return;
        BlockState s=l.getBlockState(p); if(!(s.getBlock() instanceof DoorBlock))return;
        if(s.getValue(DoorBlock.HALF)==DoubleBlockHalf.UPPER)p=p.below();
        s=l.getBlockState(p); if(!(s.getBlock() instanceof DoorBlock) || !s.getValue(DoorBlock.OPEN))return;
        boolean canClose=clearDoor(l,p,s);
        if(canClose)((DoorBlock)s.getBlock()).setOpen(r,l,s,p,false);
        if(!calm(r) || PENDING.containsKey(r))return;
        int repeats=r.getRandom().nextFloat()<0.35F?1+r.getRandom().nextInt(2):0;
        if(!canClose || repeats>0) PENDING.put(r,new Check(l,p,canClose?Stage.DOOR_OPEN:Stage.DOOR_CLOSE,6,repeats));
    }
    private static boolean clearDoor(ServerLevel l,BlockPos p,BlockState s) {
        if(s.getValue(DoorBlock.POWERED) || l.hasNeighborSignal(p) || l.hasNeighborSignal(p.above()))return false;
        var box=new AABB(p).expandTowards(0,1,0).inflate(0.15D,0,0.15D);
        return l.getEntitiesOfClass(LivingEntity.class,box,e->e.isAlive() && !e.isSpectator()).isEmpty();
    }
    private static boolean sameDoor(ServerLevel l,Check c,BlockState s) {
        if(!s.is(c.initial.getBlock()) || !(s.getBlock() instanceof DoorBlock) || s.getValue(DoorBlock.HALF)!=DoubleBlockHalf.LOWER
                || s.getValue(DoorBlock.FACING)!=c.initial.getValue(DoorBlock.FACING)
                || s.getValue(DoorBlock.HINGE)!=c.initial.getValue(DoorBlock.HINGE))return false;
        var top=l.getBlockState(c.p.above());
        return top.is(s.getBlock()) && top.getValue(DoorBlock.HALF)==DoubleBlockHalf.UPPER;
    }
    private static void cancel(Resident r,ServerLevel l, Check c) {
        finishLid(r,l,true);
        if(c.stage==Stage.DOOR_CLOSE && r.distanceToSqr(Vec3.atCenterOf(c.p))<=10.24D && l.hasChunkAt(c.p)){
            var s=l.getBlockState(c.p);
            if(sameDoor(l,c,s) && s.getValue(DoorBlock.OPEN) && clearDoor(l,c.p,s))
                ((DoorBlock)s.getBlock()).setOpen(r,l,s,c.p,false);
        }
        PENDING.remove(r);
    }
    public static void tick(Resident r,ServerLevel l) {
        var c=PENDING.get(r); if(c==null)return;
        if(!applies(r)|| !calm(r)|| !l.hasChunkAt(c.p) || l.getGameTime()>c.expires || r.distanceToSqr(Vec3.atCenterOf(c.p))>(c.mayReturn?30.25D:10.24D)) {
            cancel(r,l,c);return;
        }
        if(--c.wait>0)return;
        if(c.stage!=Stage.BOX_CLOSE && !NavOps.canInteract(r,c.p,3.2D)) {
            if(c.mayReturn && (c.stage==Stage.BOX || c.stage==Stage.DOOR_OPEN)) return;
            cancel(r,l,c); return;
        }
        var s=l.getBlockState(c.p);
        if(c.stage==Stage.BOX || c.stage==Stage.BOX_CLOSE) {
            if(!(s.getBlock() instanceof ChestBlock) || c.original.get()==null || l.getBlockEntity(c.p)!=c.original.get()) {
                cancel(r,l,c); return;
            }
            if(c.stage==Stage.BOX_CLOSE){
                finishLid(r,l,true);
                if(--c.repeats==0){PENDING.remove(r);return;}
                c.stage=Stage.BOX;c.wait=7;
            } else {
                var lid=halves(l,c.p);
                if(lid==null || NORMAL.containsKey(r) || Arrays.stream(lid.halves).anyMatch(h->
                        ChestBlockEntity.getOpenCount(l,h.pos)>0 || ChestBlock.isChestBlockedAt(l,h.pos))) {
                    cancel(r,l,c);return;
                }
                r.getLookControl().setLookAt(c.p.getX()+0.5,c.p.getY()+0.5,c.p.getZ()+0.5);
                beginLid(r,l,c.p,true); c.stage=Stage.BOX_CLOSE;c.wait=6;
            }
        } else {
            if(!sameDoor(l,c,s)){PENDING.remove(r);return;}
            if(!clearDoor(l,c.p,s)){
                if(c.stage==Stage.DOOR_CLOSE && ++c.doorRetries<5){c.wait=6;return;}
                PENDING.remove(r);return;
            }
            boolean open=c.stage==Stage.DOOR_OPEN;
            if(s.getValue(DoorBlock.OPEN)==open){PENDING.remove(r);return;} // another hand has acted
            r.getLookControl().setLookAt(c.p.getX()+0.5,c.p.getY()+1,c.p.getZ()+0.5);
            ((DoorBlock)s.getBlock()).setOpen(r,l,s,c.p,open);
            if(!open && --c.repeats<=0){PENDING.remove(r);return;}
            c.stage=open?Stage.DOOR_CLOSE:Stage.DOOR_OPEN;c.wait=6;
        }
    }
    /** Idle-only short return. A running job, escort, emergency or combat goal owns MOVE first. */
    static final class ReturnLook extends net.minecraft.world.entity.ai.goal.Goal {
        private final Resident r;
        private net.minecraft.world.level.pathfinder.Path route;
        private Check target;
        ReturnLook(Resident r) { this.r=r;setFlags(EnumSet.of(Flag.MOVE,Flag.LOOK)); }
        @Override public boolean canUse(){
            var c=PENDING.get(r);if(c==null||!c.mayReturn||!calm(r)||c.stage==Stage.BOX_CLOSE||c.stage==Stage.DOOR_CLOSE)return false;
            double d=r.distanceToSqr(Vec3.atCenterOf(c.p)); if(d<=7.85D||d>30.25D)return false;
            if(c.triedReturn)return false;
            c.triedReturn=true;
            Set<BlockPos> stand=new LinkedHashSet<>();
            for(var dir:net.minecraft.core.Direction.Plane.HORIZONTAL) {
                var adjacent=c.p.relative(dir);
                for(int y=-1;y<=1;y++){
                    var p=adjacent.offset(0,y,0);if(NavOps.isStandable(r.level(),p))stand.add(p);
                }
            }
            if(stand.isEmpty())return false;
            route=r.getNavigation().createPath(stand,0);
            if(route==null||!route.canReach())return false;
            target=c;return true;
        }
        @Override public void start(){r.getNavigation().moveTo(route,com.bmf.bmfstown.config.Config.STROLL_SPEED.get());}
        @Override public boolean canContinueToUse(){
            return target!=null && target==PENDING.get(r) && calm(r) && !r.getNavigation().isDone()
                    && !NavOps.canInteract(r,target.p,2.5D);
        }
        @Override public void stop(){if(r.getNavigation().getPath()==route)r.getNavigation().stop();target=null;route=null;}
    }
    @SubscribeEvent public static void leave(EntityLeaveLevelEvent e) {
        if(e.getEntity() instanceof Resident r && e.getLevel() instanceof ServerLevel l) {
            Check c=PENDING.get(r);if(c!=null)cancel(r,l,c);
            finishLid(r,l,false);
        }
    }
}