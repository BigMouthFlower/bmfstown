package com.bmf.bmfstown.smithing;

import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.Events;
import com.bmf.bmfstown.entity.domain.EventType;
import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.social.DialogEngine;
import com.bmf.bmfstown.entity.SmithFacilities;
import com.bmf.bmfstown.entity.SmithWork;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.smith.SmithGear;
import com.bmf.bmfstown.town.ArmoryOrders;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.SavedData;
import java.util.*;

/** Global personal escrow: no claim depends on the continued existence of a particular town or smith. */
public final class SmithOrders extends SavedData {
    private final LinkedHashMap<UUID,CompoundTag> rows = new LinkedHashMap<>();
    public static final List<String> ACTIONS=List.of("repair","rename","temper","quench","gild","leather","chain","wing","mask","turtle","remove_gild","remove_leather","remove_chain","remove_wing","remove_mask","remove_turtle","repair_wing","lamp","remove_lamp");
    public static SmithOrders get(ServerLevel l){return l.getServer().overworld().getDataStorage().computeIfAbsent(new Factory<>(SmithOrders::new,SmithOrders::load),"bmf_smith_commissions");}
    public static SmithOrders load(CompoundTag tag,HolderLookup.Provider lookup){var d=new SmithOrders();for(Tag t:tag.getList("Orders",Tag.TAG_COMPOUND)){var o=(CompoundTag)t;if(o.hasUUID("Id")&&o.hasUUID("Owner")) d.rows.put(o.getUUID("Id"),o.copy());}return d;}
    @Override public CompoundTag save(CompoundTag tag,HolderLookup.Provider lookup){var ls=new ListTag();rows.values().forEach(o->ls.add(o.copy()));tag.put("Orders",ls);return tag;}
    public record Work(UUID id,String action,ItemStack item,int workTicks,int stage,int stageTicks){}
    public static Work next(Resident smith){
        if(!(smith.level() instanceof ServerLevel l)||!smith.isAlive()||smith.getProfession()!=ProfessionType.BLACKSMITH||smith.boundTown()==null)return null;
        for (var order : get(l).rows.values()) {
            if (!matches(smith, order)) continue;
            String action = order.getString("Op");
            var steps = SmithWork.steps(SmithWork.op(action));
            int stage = order.getInt("Stage");
            if (stage < 0 || stage >= steps.size() || !SmithFacilities.missing(smith, action).isEmpty()
                    || SmithFacilities.nearest(l, smith.boundTown(), smith, steps.get(stage)) == null) continue;
            return new Work(order.getUUID("Id"), action, read(l, order, "Item"),
                    order.getInt("Ticks"), stage, order.getInt("Progress"));
        }
        return null;
    }
    private static boolean matches(Resident s,CompoundTag o){return o!=null&&!o.getBoolean("Done")&&s.getProfession()==ProfessionType.BLACKSMITH&&s.isAlive()&&s.boundTown()!=null&&s.getUUID().equals(o.getUUID("Smith"))&&s.boundTown().id().equals(o.getUUID("Town"))&&SmithWork.allowed(s,o.getString("Op"));}
    public static Work active(Resident smith,UUID id){
        if(id==null||!(smith.level() instanceof ServerLevel l))return null;var o=get(l).rows.get(id);
        return !matches(smith,o)?null:new Work(id,o.getString("Op"),ItemStack.EMPTY,o.getInt("Ticks"),o.getInt("Stage"),o.getInt("Progress"));
    }
    /** Lock the actual work budget at the first occupied work stage, not at quote or travel time. */
    public static int beginWork(Resident smith, UUID id) {
        if (!(smith.level() instanceof ServerLevel level)) return 0;
        var database = get(level);
        var order = database.rows.get(id);
        if (!matches(smith, order)) return 0;
        if (!order.getBoolean("Started")) {
            // A save made before Started was introduced can already have real progress.
            if (order.getInt("Stage") == 0 && order.getInt("Progress") == 0) {
                var host = read(level, order, "Item");
                String action = order.getString("Op");
                var target = action.equals("repair_wing")
                        ? SmithGear.part(host, "wing", level.registryAccess()) : host;
                if (target.isEmpty()) return 0;
                order.putInt("Ticks", SmithWork.orderTicks(smith, action, target));
            }
            order.putBoolean("Started", true);
            database.setDirty();
        }
        return order.getInt("Ticks");
    }

    public static void advance(Resident s,UUID id,int stage,int stageTicks){var d=get((ServerLevel)s.level());var o=d.rows.get(id);if(matches(s,o)){o.putInt("Stage",stage);o.putInt("Progress",stageTicks);d.setDirty();}}
    private static ItemStack read(ServerLevel l,CompoundTag o,String key){return ItemStack.parseOptional(l.registryAccess(),o.getCompound(key));}
    public static boolean complete(Resident s,UUID id){var l=(ServerLevel)s.level();var d=get(l);var o=d.rows.get(id);if(!matches(s,o))return false;
        var item=read(l,o,"Item");if(item.isEmpty())return false;String op=o.getString("Op");var extras=new ArrayList<ItemStack>();
        if(op.equals("repair")){if(!item.isDamaged())return false;item.setDamageValue(0);}
        else if(op.equals("repair_wing")){var wing=SmithGear.part(item,"wing",l.registryAccess());if(wing.isEmpty()||!wing.isDamaged())return false;wing.setDamageValue(0);SmithGear.updateWing(item,wing,l.registryAccess());}
        else if(op.equals("rename"))item.set(DataComponents.CUSTOM_NAME,Component.literal(o.getString("Name")));
        else if(!SmithOrderGear.process(l,item,op,o.getList("Paid",Tag.TAG_COMPOUND),extras))return false;
        com.bmf.bmfstown.workmanship.WorkCredit.processed(s,item,op);
        o.put("Item",item.save(l.registryAccess()));o.put("Paid",saveItems(l,extras));o.putBoolean("Done",true);o.putBoolean("Deliver",true);d.setDirty();
        // Mark the durable escrow as done before granting XP. Delivery, manual pickup and
        // a repeated completion call cannot settle this order a second time.
        SmithWork.awardCompletion(s, SmithWork.op(op));
        if(op.equals("repair")||op.equals("repair_wing"))SmithWork.repaired(s);return true;
    }
    static ListTag saveItems(ServerLevel l,List<ItemStack> list){var ls=new ListTag();for(var stack:list)if(!stack.isEmpty())ls.add(stack.save(l.registryAccess()));return ls;}
    public record Plan(int slot,String op,ItemStack item,List<Charge> charges,int ticks){}
    public record Charge(int slot,ItemStack stack){}
    public static boolean repairMat(ItemStack target,ItemStack m){return !m.isEmpty()&&!m.is(target.getItem())&&!m.isDamageableItem()&&ArmoryOrders.slotFor(m)==null&&m.getComponentsPatch().isEmpty()&&target.getItem().isValidRepairItem(target,m);}
    public static int repairCost(ItemStack workpiece,Resident smith) {
        int per=SmithWork.repairAmount(workpiece,smith);
        return (int)((workpiece.getDamageValue()+(long)per-1)/per);
    }
    public static String quote(ServerPlayer p,Resident smith,int selected,String op,String label,List<Plan> plans){
        return quote(p,smith,selected,op,label,plans,new CompoundTag());
    }
    public static String quote(ServerPlayer p,Resident smith,int selected,String op,String label,List<Plan> plans,CompoundTag details){
        return quote(p,smith,selected,op,label,plans,details,new int[0]);
    }
    public static String quote(ServerPlayer p,Resident smith,int selected,String op,String label,List<Plan> plans,CompoundTag details,int[] slots){
        if(smith==null)return "unavailable";
        if(smith.getProfession()!=ProfessionType.BLACKSMITH||smith.boundTown()==null||!smith.isAlive()||!ACTIONS.contains(op)||!SmithWork.allowed(smith,op))return "perk";
        var chosen=new java.util.HashSet<Integer>();
        if(slots.length>p.getInventory().getContainerSize() || slots.length>1&&op.equals("rename"))return "select";
        for(int id:slots)
            if(id<0||id>=p.getInventory().getContainerSize()||!chosen.add(id))return "select";
        if(!chosen.isEmpty()&&!chosen.contains(selected))return "select";
        boolean shortage=false;var shortageText=new ListTag();
        var inv=p.getInventory();var remaining=new ArrayList<ItemStack>();for(int i=0;i<inv.getContainerSize();i++)remaining.add(inv.getItem(i).copy());
        if(selected<-1||selected>=remaining.size()||selected==-1&&!op.equals("repair"))return "select";
        var missing=SmithFacilities.missing(smith,op);if(!missing.isEmpty())return missing;
        for(int slot=0;slot<remaining.size();slot++){if(chosen.isEmpty() ? selected!=-1&&selected!=slot : !chosen.contains(slot))continue;var item=remaining.get(slot);if(item.isEmpty()||item.getCount()!=1||!item.isDamageableItem()||slot>=36&&net.minecraft.world.item.enchantment.EnchantmentHelper.has(item,net.minecraft.world.item.enchantment.EnchantmentEffectComponents.PREVENT_ARMOR_CHANGE)&&!p.isCreative())continue;
            boolean repair=op.equals("repair")||op.equals("repair_wing");
            var workpiece=op.equals("repair_wing")?SmithGear.part(item,"wing",p.registryAccess()):item;
            if(repair&&(workpiece.isEmpty()||!workpiece.isDamaged()))continue;
            if(op.equals("rename")&&(label.isBlank()||label.length()>50||label.codePoints().anyMatch(Character::isISOControl)))return "name";
            if(!op.equals("rename")&&!repair&&!SmithOrderGear.supports(item,op))continue;
            int need=repair?repairCost(workpiece,smith):SmithOrderGear.price(item,op);int requested=need;
            var charges=new ArrayList<Charge>();for(int i=0;i<36&&need>0;i++){var m=remaining.get(i);if(i==slot||chosen.contains(i)||m.isEmpty()||!(repair?repairMat(workpiece,m):SmithOrderGear.isMaterial(item,op,m)))continue;int n=Math.min(need,m.getCount());charges.add(new Charge(i,m.copyWithCount(n)));m.shrink(n);need-=n;}
            if(need>0){shortage=true;var d=new CompoundTag();d.putString("For",workpiece.getHoverName().getString());var material=repair?repairHint(workpiece):SmithGear.material(item,op);d.putString("Material",material.isEmpty()?"":material.getDescriptionId());d.putInt("Required",requested);d.putInt("Have",requested-need);shortageText.add(d);continue;}
            plans.add(new Plan(slot,op,item.copy(),charges,SmithWork.orderTicks(smith,op,workpiece)));remaining.set(slot,ItemStack.EMPTY);
        }
        if(shortage){plans.clear();details.put("Shortages",shortageText);return "materials";}if(!chosen.isEmpty()&&plans.size()!=chosen.size()){plans.clear();return "select";}return plans.isEmpty()?"select":"ok";
    }
    private static ItemStack repairHint(ItemStack target){for(var i:net.minecraft.core.registries.BuiltInRegistries.ITEM){var m=i.getDefaultInstance();if(repairMat(target,m))return m;}return ItemStack.EMPTY;}
    /** Exact single-item quote preview; only copies are passed into gear operations. */
    public static ItemStack previewResult(ServerPlayer p,Plan plan,String label){
        var result=plan.item.copy();var op=plan.op;var l=p.serverLevel();
        if(op.equals("repair"))result.setDamageValue(0);
        else if(op.equals("repair_wing")){var wing=SmithGear.part(result,"wing",l.registryAccess());wing.setDamageValue(0);SmithGear.updateWing(result,wing,l.registryAccess());}
        else if(op.equals("rename"))result.set(DataComponents.CUSTOM_NAME,Component.literal(label));
        else if(!SmithOrderGear.process(l,result,op,saveItems(l,plan.charges.stream().map(Charge::stack).toList()),new ArrayList<>()))return ItemStack.EMPTY;
        return result;
    }
    public boolean submit(ServerPlayer p,Resident s,List<Plan> plans,String name){
        if(plans.isEmpty()||s.boundTown()==null)return false;
        var inv=p.getInventory();var sim=new ArrayList<ItemStack>();for(int i=0;i<inv.getContainerSize();i++)sim.add(inv.getItem(i).copy());
        var orders=new ArrayList<CompoundTag>();var l=p.serverLevel();
        for(var plan:plans){if(!ItemStack.matches(sim.get(plan.slot),plan.item))return false;sim.set(plan.slot,ItemStack.EMPTY);var paid=new ArrayList<ItemStack>();
            for(var c:plan.charges){var m=sim.get(c.slot);if(!ItemStack.isSameItemSameComponents(m,c.stack)||m.getCount()<c.stack.getCount())return false;m.shrink(c.stack.getCount());paid.add(c.stack);}
            var o=new CompoundTag();o.putUUID("Id",UUID.randomUUID());o.putUUID("Owner",p.getUUID());o.putUUID("Town",s.boundTown().id());o.putUUID("Smith",s.getUUID());o.putString("SmithName",s.getName().getString());o.putString("Op",plan.op);o.putString("Name",name);o.putInt("Slot",plan.slot);o.putInt("Ticks",plan.ticks);o.put("Item",plan.item.save(l.registryAccess()));o.put("Paid",saveItems(l,paid));orders.add(o);}
        for(int i=0;i<sim.size();i++)if(!ItemStack.matches(sim.get(i),inv.getItem(i)))inv.setItem(i,sim.get(i));
        for(var o:orders)rows.put(o.getUUID("Id"),o);setDirty();inv.setChanged();p.inventoryMenu.broadcastChanges();return true;
    }
    public List<CompoundTag> owned(UUID owner){return rows.values().stream().filter(o->owner.equals(o.getUUID("Owner"))).map(CompoundTag::copy).toList();}
    public enum Delivery { NONE, INVENTORY, GROUND }
    public record Recipient(UUID id, ServerPlayer player) {}

    private static boolean readyFor(CompoundTag row, Resident smith) {
        return row != null && row.getBoolean("Done") && row.getBoolean("Deliver")
                && smith.isAlive() && smith.getProfession()==ProfessionType.BLACKSMITH
                && smith.getUUID().equals(row.getUUID("Smith"))
                && row.getUUID("Town").equals(smith.getIdentity().townId());
    }

    public Recipient nextRecipient(Resident smith, Set<UUID> deferred) {
        for (var row : rows.values()) {
            if (!readyFor(row,smith) || deferred.contains(row.getUUID("Id"))) continue;
            var player=smith.level().getPlayerByUUID(row.getUUID("Owner"));
            if (player instanceof ServerPlayer p && p.isAlive() && !p.isSpectator() && !p.isRemoved())
                return new Recipient(row.getUUID("Id"),p);
        }
        return null;
    }

    public boolean pending(Resident smith, Recipient recipient) {
        var p=recipient.player();
        var row=rows.get(recipient.id());
        return readyFor(row,smith) && p.getUUID().equals(row.getUUID("Owner"))
                && p.level()==smith.level() && p.isAlive() && !p.isRemoved() && !p.isSpectator();
    }

    @Occurrence(value="smith.order.handoff",topic="smith.order")
    public Delivery deliver(Resident smith,ServerPlayer player,UUID id) {
        var result=transfer(smith,player,id);
        if (result==Delivery.NONE) return result;
        boolean busy=!DialogEngine.isMouthFree(smith,player.serverLevel().getGameTime());
        if (result==Delivery.GROUND) Events.happen(smith,player.serverLevel(),EventType.SMITH_HANDOFF_GROUND);
        else Events.happen(smith,player.serverLevel(),EventType.SMITH_HANDOFF);
        if (busy) player.displayClientMessage(Component.literal("<").append(smith.getName()).append("> ")
                .append(Component.translatable(result==Delivery.GROUND ?
                        "dialog.bmfstown.smith.delivery_ground" : "dialog.bmfstown.smith.delivery")),false);
        return result;
    }

    private Delivery transfer(Resident smith,ServerPlayer player,UUID id) {
        if (!pending(smith,new Recipient(id,player)) || smith.distanceToSqr(player)>9
                || !smith.hasLineOfSight(player)) return Delivery.NONE;
        if (collect(player,id,false)) return Delivery.INVENTORY;
        // Only the actual leftovers can be dropped. Remove escrow before spawning entities
        // so callbacks and manual claim packets cannot claim the same stack again.
        var row=rows.remove(id);
        if (row==null) return Delivery.NONE;
        var level=player.serverLevel();
        boolean dropped=false;
        var item=read(level,row,"Item");
        if (!item.isEmpty() && dropAtOwner(player,item)) {
            dropped=true;
            row.put("Item",new CompoundTag());
        }
        var remaining=new ListTag();
        for (var tag:row.getList("Paid",Tag.TAG_COMPOUND)) {
            var part=ItemStack.parseOptional(level.registryAccess(),(CompoundTag)tag);
            if (!part.isEmpty() && dropAtOwner(player,part)) dropped=true;
            else remaining.add(tag.copy());
        }
        row.put("Paid",remaining);
        if (!row.getCompound("Item").isEmpty() || !remaining.isEmpty()) rows.put(id,row);
        setDirty();
        return dropped ? Delivery.GROUND : Delivery.NONE;
    }

    private static boolean dropAtOwner(ServerPlayer p,ItemStack item) {
        var entity=new net.minecraft.world.entity.item.ItemEntity(p.serverLevel(),p.getX(),p.getY(),p.getZ(),item.copy());
        entity.setTarget(p.getUUID());
        entity.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
        entity.setDefaultPickUpDelay();
        return p.serverLevel().addFreshEntity(entity);
    }

    /** Untransferred stacks remain in escrow, including partially transferred repair materials. */
    public boolean collect(ServerPlayer p,UUID id,boolean cancel){
        var o=rows.get(id);if(o==null||!p.getUUID().equals(o.getUUID("Owner"))||!o.getBoolean("Done")&&!cancel)return false;
        if(cancel)o.putBoolean("Done",true);var l=p.serverLevel();var inv=p.getInventory();var item=read(l,o,"Item");
        int slot=o.getInt("Slot");if(!item.isEmpty()&&slot>=0&&slot<inv.getContainerSize()&&inv.getItem(slot).isEmpty()){inv.setItem(slot,item.copy());item=ItemStack.EMPTY;}
        // Vanilla Inventory.add may discard remainders in creative mode. Use explicit ordinary storage slots.
        insert(p,item);o.put("Item",item.saveOptional(l.registryAccess()));var leftover=new ArrayList<ItemStack>();
        for(Tag t:o.getList("Paid",Tag.TAG_COMPOUND)){var m=ItemStack.parseOptional(l.registryAccess(),(CompoundTag)t);insert(p,m);if(!m.isEmpty())leftover.add(m);}
        o.put("Paid",saveItems(l,leftover));if(item.isEmpty()&&leftover.isEmpty())rows.remove(id);setDirty();inv.setChanged();p.inventoryMenu.broadcastChanges();return !rows.containsKey(id);
    }
    static void insert(ServerPlayer p,ItemStack item){var inv=p.getInventory();for(int i=0;i<36&&!item.isEmpty();i++){var a=inv.getItem(i);if(ItemStack.isSameItemSameComponents(a,item)){int n=Math.min(item.getCount(),Math.max(0,a.getMaxStackSize()-a.getCount()));a.grow(n);item.shrink(n);}}for(int i=0;i<36&&!item.isEmpty();i++)if(inv.getItem(i).isEmpty()){int n=Math.min(item.getCount(),item.getMaxStackSize());inv.setItem(i,item.split(n));}}
}