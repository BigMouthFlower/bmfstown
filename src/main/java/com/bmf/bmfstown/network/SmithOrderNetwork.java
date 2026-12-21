package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.smithing.SmithOrders;
import com.bmf.bmfstown.town.TownResidentDirectory;
import com.bmf.bmfstown.town.TownSaveData;
import io.netty.buffer.ByteBuf;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.*;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import java.util.*;

@EventBusSubscriber(modid=BmfTown.MOD_ID)
public final class SmithOrderNetwork {
    private static final class Session{
        final UUID token=UUID.randomUUID(),town; UUID smith;final String dim; final BlockPos desk;
        final TownProductionNetwork.PlanningSession planning;
        long holdingUntil=Long.MIN_VALUE;
        List<SmithOrders.Plan> plans=List.of();UUID quote;String op="",name="";int slot;
        Session(ServerPlayer p,Resident s,BlockPos d){this(p,s,d,null);}
        Session(ServerPlayer p,Resident s,BlockPos d,TownProductionNetwork.PlanningSession plan){
            smith=s==null?null:s.getUUID();town=s==null?null:s.getIdentity().townId();
            dim=p.level().dimension().location().toString();desk=d;planning=plan;
        }
        Resident smith(ServerPlayer p){if(smith==null||!dim.equals(p.level().dimension().location().toString())||!(p.serverLevel().getEntity(smith) instanceof Resident r)||r.getProfession()!=ProfessionType.BLACKSMITH||!r.isAlive()||r.boundTown()==null||!r.boundTown().id().equals(town))return null;
        if(planning!=null)return TownProductionNetwork.smithTown(p,planning)!=null && !r.getIdentity().isForeignVisitor()
                && !r.getIdentity().isWanderer() ? r : null;
        if(desk==null)return p.canInteractWithEntity(r,0)?r:null;
        return p.canInteractWithBlock(desk,0)&&r.boundTown().workshop().stations.contains(desk.asLong())&&p.level().getBlockState(desk).is(BlockTags.ANVIL)?r:null;}
    }
    private static final Map<ServerPlayer,Session> SESSIONS=new WeakHashMap<>();
    public record Request(CompoundTag data) implements CustomPacketPayload {
        public static final Type<Request> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID,"smith_order_request"));
        public Type<Request> type(){return TYPE;}
    }
    public record View(CompoundTag data) implements CustomPacketPayload {
        public static final Type<View> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID,"smith_order_view"));
        public Type<View> type(){return TYPE;}
    }
    public static void register(PayloadRegistrar r){
        r.playToServer(Request.TYPE,ByteBufCodecs.COMPOUND_TAG.map(Request::new,Request::data),(m,c)->c.enqueueWork(()->{if(c.player() instanceof ServerPlayer p)handle(p,m.data());}));
        r.playToClient(View.TYPE,ByteBufCodecs.COMPOUND_TAG.map(View::new,View::data),(m,c)->c.enqueueWork(()->com.bmf.bmfstown.client.SmithOrderScreen.receive(m.data())));
    }
    @SubscribeEvent public static void cmd(RegisterCommandsEvent e){e.getDispatcher().register(Commands.literal("smithorders").executes(c->{open(c.getSource().getPlayerOrException(),null,null);return 1;}));}
    @SubscribeEvent public static void entity(PlayerInteractEvent.EntityInteractSpecific e){
        if(e.getHand()!=InteractionHand.MAIN_HAND||!e.getEntity().isShiftKeyDown()||!e.getItemStack().isEmpty()||!(e.getTarget() instanceof Resident s)||s.getProfession()!=ProfessionType.BLACKSMITH)return;
        if(e.getEntity() instanceof ServerPlayer p&&s.boundTown()!=null&&p.canInteractWithEntity(s,0))open(p,s,null);
        e.setCancellationResult(InteractionResult.sidedSuccess(e.getLevel().isClientSide));e.setCanceled(true);}
    @SubscribeEvent public static void block(PlayerInteractEvent.RightClickBlock e){
        if(e.getHand()!=InteractionHand.MAIN_HAND||!e.getEntity().isShiftKeyDown()||!e.getItemStack().isEmpty()||!e.getLevel().getBlockState(e.getPos()).is(BlockTags.ANVIL)||!(e.getEntity() instanceof ServerPlayer p)||!p.canInteractWithBlock(e.getPos(),0))return;
        var level=p.serverLevel();var all=new ArrayList<Resident>();for(var t:TownSaveData.get(level).allTowns()){
            if(!t.dimension().equals(level.dimension().location().toString())||!t.workshop().stations.contains(e.getPos().asLong()))continue;
            for(var m:TownResidentDirectory.get(level).residents(t.id()))if(level.getEntity(m.id()) instanceof Resident s&&s.getProfession()==ProfessionType.BLACKSMITH&&s.boundTown()!=null&&s.boundTown().id().equals(t.id()))all.add(s);}
        if(all.isEmpty())return;
        all.sort(Comparator.comparingDouble(r->r.distanceToSqr(p)));open(p,all.get(0),e.getPos());e.setCancellationResult(InteractionResult.CONSUME);e.setCanceled(true);}
    public static boolean holding(ServerPlayer player,Resident smith){
        var session=SESSIONS.get(player);
        return session!=null && session.planning==null && session.desk==null && session.holdingUntil>=player.serverLevel().getGameTime()
                && player.isAlive() && !player.isSpectator() && !player.isRemoved()
                && (player.containerMenu==player.inventoryMenu || player.containerMenu instanceof com.bmf.bmfstown.menu.ResidentMenu)
                && session.smith(player)==smith;
    }
    private static void hold(ServerPlayer p,Session session,Resident smith){
        if(session.planning==null && session.desk==null && smith!=null && smith.tryAcquireInteraction(p))
            session.holdingUntil=p.serverLevel().getGameTime()+100;
    }
    public static void open(ServerPlayer p,Resident smith,BlockPos desk){
        if(desk==null&&smith!=null&&!smith.tryAcquireInteraction(p))return;
        var s=new Session(p,smith,desk);
        SESSIONS.put(p,s);
        hold(p,s,smith);
        send(p,s,true,new CompoundTag());
    }
    static boolean planningCandidate(Resident resident, UUID town) {
        return resident.isAlive() && !resident.isRemoved() && resident.getProfession()==ProfessionType.BLACKSMITH
                && !resident.getIdentity().isForeignVisitor() && !resident.getIdentity().isWanderer()
                && town.equals(resident.getIdentity().townId()) && resident.boundTown()!=null
                && town.equals(resident.boundTown().id());
    }
    private static List<Resident> planningSmiths(ServerPlayer p, UUID town) {
        var level = p.serverLevel();
        return TownResidentDirectory.get(level).residents(town).stream().map(m -> level.getEntity(m.id()))
                .filter(Resident.class::isInstance).map(Resident.class::cast)
                .filter(r -> planningCandidate(r,town)).sorted(Comparator.comparing(Resident::getUUID)).toList();
    }
    static boolean openPlanning(ServerPlayer p,TownProductionNetwork.PlanningSession plan,UUID request){
        var town=TownProductionNetwork.smithTown(p,plan);
        if(town==null)return false;
        var choices=planningSmiths(p,town.id());
        if(choices.isEmpty())return false;
        var s=new Session(p,choices.getFirst(),null,plan);
        SESSIONS.put(p,s);
        var data=new CompoundTag();
        data.putUUID("PlanningRequest",request);
        send(p,s,true,data);
        return true;
    }
    static void handle(ServerPlayer p,CompoundTag m){String action=m.getString("Action");
        if(action.equals("openResident")){if(p.containerMenu instanceof com.bmf.bmfstown.menu.ResidentMenu menu && p.level().getEntity(m.getInt("Entity")) instanceof Resident s&&s==menu.getResident()&&menu.getCarried().isEmpty()&&s.getProfession()==ProfessionType.BLACKSMITH&&s.boundTown()!=null&&p.canInteractWithEntity(s,0)){var session=new Session(p,s,null);SESSIONS.put(p,session);hold(p,session,s);var opening=new CompoundTag();opening.putInt("MenuEntity",s.getId());send(p,session,true,opening);}return;}
        var s=SESSIONS.get(p);if(!p.isAlive()||p.isSpectator()||s==null||!m.hasUUID("Session")||!s.token.equals(m.getUUID("Session")))return;
        var smith=s.smith(p);
        if(action.equals("close")){
            SESSIONS.remove(p);
            if(smith!=null && s.planning==null && s.desk==null && p.containerMenu==p.inventoryMenu) smith.releaseInteraction(p);
            return;
        }
        if(s.planning!=null && TownProductionNetwork.smithTown(p,s.planning)==null){
            if (!action.equals("hold")) {
                var out=new CompoundTag();out.putString("Feedback","plan_expired");send(p,s,false,out);
            }
            return;
        }
        if(action.equals("hold")){hold(p,s,smith);return;}
        if(action.equals("refresh")||action.equals("submit")) s.holdingUntil=Long.MIN_VALUE;
        var out=new CompoundTag();var db=SmithOrders.get(p.serverLevel());
        if(action.equals("cycleSmith") && s.planning!=null){
            var candidates=planningSmiths(p,s.town);
            int i=smith==null ? -1 : candidates.indexOf(smith);
            if(!candidates.isEmpty())s.smith=candidates.get((i+1)%candidates.size()).getUUID();
            s.quote=null;s.plans=List.of();
            out.putString("Feedback",candidates.isEmpty()?"unavailable":"");
        }else if(action.equals("cycleSmith") && smith!=null && s.desk!=null){
            var candidates=TownResidentDirectory.get(p.serverLevel()).residents(s.town).stream().map(member->p.serverLevel().getEntity(member.id())).filter(e->e instanceof Resident).map(e->(Resident)e).filter(r->r.isAlive()&&r.getProfession()==ProfessionType.BLACKSMITH&&r.boundTown()!=null&&s.town.equals(r.boundTown().id())).sorted(Comparator.comparing(Resident::getUUID)).toList();
            int i=candidates.indexOf(smith);if(!candidates.isEmpty())s.smith=candidates.get((i+1)%candidates.size()).getUUID();s.quote=null;s.plans=List.of();
        }else if(action.equals("preview")||action.equals("submit")){
            var plans=new ArrayList<SmithOrders.Plan>();var op=m.getString("Op");int slot=m.getInt("Slot");var name=m.getString("Name");if(name.length()>50)return;
            String msg=SmithOrders.quote(p,smith,slot,op,name,plans,out,m.getIntArray("Slots"));
            if(action.equals("preview")){s.plans=List.copyOf(plans);s.name=name;s.slot=slot;s.op=op;s.quote=UUID.randomUUID();
                if(msg.equals("ok")){out.putUUID("Quote",s.quote);out.putInt("Ticks",plans.stream().mapToInt(SmithOrders.Plan::ticks).sum());var groups=new ArrayList<ItemStack>();var counts=new ArrayList<Integer>();for(var pl:plans)for(var ch:pl.charges()){int i=0;while(i<groups.size()&&!ItemStack.isSameItemSameComponents(groups.get(i),ch.stack()))i++;if(i==groups.size()){groups.add(ch.stack());counts.add(0);}counts.set(i,counts.get(i)+ch.stack().getCount());}
                var materials=new ListTag();var materialRows=new ListTag();for(int j=0;j<groups.size();j++){var sample=groups.get(j);int held=0;for(int i=0;i<36;i++){var st=p.getInventory().getItem(i);if(ItemStack.isSameItemSameComponents(sample,st))held+=st.getCount();}var row=new CompoundTag();row.putString("NameJson",Component.Serializer.toJson(sample.getHoverName(),p.registryAccess()));row.putInt("Required",counts.get(j));row.putInt("Have",held);materialRows.add(row);materials.add(StringTag.valueOf(sample.getHoverName().getString()+" ×"+counts.get(j)+" / "+held));}out.put("Materials",materials);out.put("MaterialRows",materialRows);out.putInt("Count",plans.size());if(plans.size()==1)out.put("Preview",SmithOrders.previewResult(p,plans.getFirst(),name).saveOptional(p.registryAccess()));}
            }else{boolean valid=msg.equals("ok")&&s.quote!=null&&m.hasUUID("Quote")&&s.quote.equals(m.getUUID("Quote"))&&s.op.equals(op)&&s.name.equals(name)&&s.slot==slot&&same(s.plans,plans);s.quote=null;s.plans=List.of();msg=valid&&db.submit(p,smith,plans,name)?"submitted":"stale";}
            out.putString("Feedback",msg);
        }else if(action.equals("claimAll")){boolean full=false;for(var o:db.owned(p.getUUID()))if(o.getBoolean("Done")&&!db.collect(p,o.getUUID("Id"),false))full=true;out.putString("Feedback",full?"full":"claimed");
        }else if((action.equals("claim")||action.equals("cancel"))&&m.hasUUID("Order")){out.putString("Feedback",db.collect(p,m.getUUID("Order"),action.equals("cancel"))?"claimed":"full");}
        else if(!action.equals("refresh"))return;send(p,s,false,out);}
    private static boolean same(List<SmithOrders.Plan> a,List<SmithOrders.Plan> b){if(a.size()!=b.size())return false;for(int i=0;i<a.size();i++){var x=a.get(i);var y=b.get(i);if(x.slot()!=y.slot()||x.ticks()!=y.ticks()||!ItemStack.matches(x.item(),y.item())||x.charges().size()!=y.charges().size())return false;for(int j=0;j<x.charges().size();j++){var c=x.charges().get(j);var d=y.charges().get(j);if(c.slot()!=d.slot()||!ItemStack.matches(c.stack(),d.stack()))return false;}}return true;}
    private static void send(ServerPlayer p,Session s,boolean open,CompoundTag out){out.putUUID("Session",s.token);out.putBoolean("Open",open);out.putBoolean("Planning",s.planning!=null);if(s.smith!=null){out.putUUID("Smith",s.smith);var cur=s.smith(p);if(cur!=null){
            out.putString("SmithName",cur.getName().getString());
            var allowed=new ListTag();
            for(String op:SmithOrders.ACTIONS) if(com.bmf.bmfstown.entity.SmithWork.allowed(cur,op))
                allowed.add(StringTag.valueOf(op));
            out.put("Allowed",allowed);
        } else if(s.planning!=null) {
            out.putString("SmithName","");
        }
        out.putBoolean("Cycle",s.planning!=null ? TownProductionNetwork.smithTown(p,s.planning)!=null
                : s.desk!=null&&cur!=null);}
        var list=new ListTag();for(var row:SmithOrders.get(p.serverLevel()).owned(p.getUUID())){var compact=new CompoundTag();for(String key:List.of("Id","Done","Op","Stage","Progress","Ticks","SmithName"))if(row.contains(key))compact.put(key,row.get(key).copy());var stack=ItemStack.parseOptional(p.registryAccess(),row.getCompound("Item"));compact.putString("ItemName",stack.getHoverName().getString());compact.putString("ItemNameJson",Component.Serializer.toJson(stack.getHoverName(),p.registryAccess()));
        if(!row.getBoolean("Done")){
            var op=com.bmf.bmfstown.entity.SmithWork.op(row.getString("Op"));var steps=com.bmf.bmfstown.entity.SmithWork.steps(op);int stage=Math.clamp(row.getInt("Stage"),0,steps.size()-1);compact.putString("Station",steps.get(stage).name().toLowerCase(Locale.ROOT));int left=-row.getInt("Progress");for(int i=stage;i<steps.size();i++)left+=com.bmf.bmfstown.entity.SmithWork.span(row.getInt("Ticks"),i,steps.size());compact.putInt("Left",Math.max(0,left));
            Resident worker=null;for(var l:p.server.getAllLevels())if(l.getEntity(row.getUUID("Smith")) instanceof Resident r){worker=r;break;}
            String status="paused";if(worker!=null&&worker.boundTown()!=null&&row.getUUID("Town").equals(worker.boundTown().id())&&com.bmf.bmfstown.entity.SmithWork.allowed(worker,row.getString("Op"))){String missing=com.bmf.bmfstown.entity.SmithFacilities.missing(worker,row.getString("Op"));if(!missing.isEmpty())status=missing;else if(!com.bmf.bmfstown.entity.SmithWork.onShift(worker,(net.minecraft.server.level.ServerLevel)worker.level()))status="offDuty";else{var next=SmithOrders.next(worker);status=next!=null&&next.id().equals(row.getUUID("Id"))?"active":"queued";}}compact.putString("Status",status);
        }list.add(compact);}out.put("Orders",list);PacketDistributor.sendToPlayer(p,new View(out));}
}