package com.bmf.bmfstown.town;

import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.WorkMode;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.SkillType;
import com.bmf.bmfstown.entity.profile.SkillTiers;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.server.level.*;
import net.minecraft.world.entity.Entity;

/** Town-owned roster. A batch changes the individual orders once, never an AI override. */
public final class GuardSquads {
    private static final class Squad {
        final UUID id;
        String name;
        boolean night;
        UUID plan;
        final Set<UUID> members = new LinkedHashSet<>();
        Squad(UUID id, String name, boolean night) { this.id=id; this.name=name; this.night=night; }
    }
    private record Order(WorkMode mode, UUID follow, BlockPos post) {
        void send(Resident r) { r.setWorkMode(mode,follow,post); }
    }
    private static final Set<String> ACTIONS=Set.of("squad_create","squad_delete","squad_rename","squad_add","squad_remove","squad_shift","squad_order");
    private final Map<UUID,Squad> squads=new LinkedHashMap<>();
    private final Map<UUID,Squad> membership=new HashMap<>();
    private final Map<UUID,Order> pending=new HashMap<>();
    private long revision;
    private long lastHandover = Long.MIN_VALUE;
    public long lastHandover() { return lastHandover; }
    public void markHandover(long boundary) { lastHandover=boundary; }

    public static boolean action(String action) { return ACTIONS.contains(action); }
    public long revision() { return revision; }

    /** A subsequent personal order supersedes an undelivered batch entry, including across dimensions. */
    public static void dismissQueued(Resident r) {
        if (!(r.level() instanceof ServerLevel level) || r.getIdentity().townId() == null) return;
        var data = TownSaveData.get(level);
        var town = data.findTown(r.getIdentity().townId());
        if (town != null && town.squads().pending.remove(r.getUUID()) != null) data.setDirty();
    }

    public boolean exists(UUID id) { return squads.containsKey(id); }
    public Set<UUID> members(UUID id) { var s=squads.get(id); return s==null?Set.of():Set.copyOf(s.members); }
    public UUID plan(UUID id) { var s=squads.get(id); return s==null?null:s.plan; }
    public void setPlan(UUID id,UUID plan) { var s=squads.get(id); if(s!=null&&!Objects.equals(plan,s.plan)){s.plan=plan;revision++;} }
    public void clearPlan(UUID id) { for(var s:squads.values()) if(id.equals(s.plan))setPlan(s.id,null); }
    public static boolean night(Resident r) {
        if(!(r.level() instanceof ServerLevel level)||r.getIdentity().townId()==null)return false;
        Town t=TownSaveData.get(level).findTown(r.getIdentity().townId());
        var s=t==null?null:t.squads().membership.get(r.getUUID()); return s!=null&&s.night;
    }
    private static void detachSquadProfile(ServerLevel level, UUID town, UUID id, Squad old) {
        if(old==null||old.plan==null)return;
        var orders=ArmoryOrders.get(level);
        if(old.plan.equals(orders.profileOf(town,id)))orders.detachProfile(town,id);
    }
    public static void forget(ServerLevel level, UUID town, UUID id) {
        if(town==null)return;
        Town t=TownSaveData.get(level).findTown(town); if(t==null)return;
        var g=t.squads(); var s=g.membership.remove(id); if(s!=null){s.members.remove(id);detachSquadProfile(level,town,id,s);}
        if(g.pending.remove(id)!=null||s!=null){g.revision++;TownSaveData.get(level).setDirty();}
    }
    static void consume(ServerLevel level,Town town,Resident resident) {
        var g=town.squads(); var order=g.pending.remove(resident.getUUID());
        if(order!=null){order.send(resident);TownSaveData.get(level).setDirty();}
    }
    private static boolean valid(ServerLevel level,Town town,UUID id, Set<UUID> warriors) {
        Entity e=level.getEntity(id);
        if(e==null)return warriors.contains(id);
        return e instanceof Resident r && r.isAlive() && !r.isRemoved() && r.getIdentity().profession()==com.bmf.bmfstown.entity.profile.ProfessionType.WARRIOR
            && town.id().equals(r.getIdentity().townId())&&!r.getIdentity().isForeignVisitor()&&!r.getIdentity().isWanderer();
    }
    public static String apply(ServerPlayer player,Town town,String action,CompoundTag data) {
        ServerLevel level=player.serverLevel();
        if(!town.isMember(player.getUUID())||!town.dimension().equals(level.dimension().location().toString())
                || TownSaveData.get(level).findTown(town.id())!=town)return "permission";
        var g=town.squads();
        if(!action(action)||!data.contains("SquadRevision",Tag.TAG_LONG)||g.revision!=data.getLong("SquadRevision"))return "invalid";
        var s=data.hasUUID("Squad")?g.squads.get(data.getUUID("Squad")):null;
        if(!action.equals("squad_create")&&s==null)return "invalid";
        String name=data.getString("Name").strip();
        if(action.equals("squad_create")||action.equals("squad_rename")){
            if(name.isBlank()||name.length()>64||name.codePoints().anyMatch(Character::isISOControl))return "bad_name";
            for(var other:g.squads.values()){
                if(action.equals("squad_rename")&&other==s)continue;
                if(other.name.strip().equalsIgnoreCase(name))return "duplicate_name";
            }
        }
        switch(action) {
        case "squad_create" -> { UUID id=UUID.randomUUID();g.squads.put(id,new Squad(id,name,data.getBoolean("Night"))); }
        case "squad_rename" -> s.name=name;
        case "squad_delete" -> {for(UUID id:s.members){g.membership.remove(id);detachSquadProfile(level,town.id(),id,s);}g.squads.remove(s.id);}
        case "squad_shift" -> {if(!data.contains("Night",Tag.TAG_BYTE))return "invalid";s.night=data.getBoolean("Night");}
        case "squad_add","squad_remove" -> {
            Set<UUID> warriors=new HashSet<>(); for(var w:TownResidentDirectory.get(level).warriors(town.id()))warriors.add(w.id());
            var rows=data.getList("Residents",Tag.TAG_COMPOUND); if(rows.isEmpty())return "invalid";
            var ids=new LinkedHashSet<UUID>();
            for(Tag tag:rows){var row=(CompoundTag)tag;if(!row.hasUUID("Id"))return "invalid";UUID id=row.getUUID("Id");
                if(!ids.add(id)||(action.equals("squad_remove") ? !s.members.contains(id) : !valid(level,town,id,warriors)))return "invalid";}
            if(action.equals("squad_add")&&s.plan!=null){
                var joining=new LinkedHashSet<>(ids);joining.removeAll(s.members);
                if(!joining.isEmpty()&&!ArmoryOrders.get(level).applyProfile(town.id(),s.plan,joining))return "invalid";
            }
            for(UUID id:ids){
                var old=g.membership.get(id); if(old==s&&action.equals("squad_add"))continue;
                if(old!=null){old.members.remove(id);g.membership.remove(id);if(action.equals("squad_remove")||s.plan==null)detachSquadProfile(level,town.id(),id,old);}
                if(action.equals("squad_add")){s.members.add(id);g.membership.put(id,s);}
            }
        }
        case "squad_order" -> {
            Order order;
            switch(data.getString("Mode")){
            case "patrol" -> order=new Order(WorkMode.NONE,null,null);
            case "follow" -> order=new Order(WorkMode.FOLLOW,player.getUUID(),null);
            case "post" -> {if(!data.contains("Post",Tag.TAG_LONG))return "invalid";var pos=BlockPos.of(data.getLong("Post"));
                if(!town.contains(pos)||level.isOutsideBuildHeight(pos)||!level.getWorldBorder().isWithinBounds(pos))return "invalid";
                order=new Order(WorkMode.GUARD_POST,null,pos);}
            default -> {return "invalid";}}
            var roster=new HashSet<UUID>();for(var w:TownResidentDirectory.get(level).warriors(town.id()))roster.add(w.id());
            for(UUID id:s.members) if(!valid(level,town,id,roster)&&level.getEntity(id)!=null)return "invalid";
            for(UUID id:s.members){var e=level.getEntity(id);if(e instanceof Resident r){g.pending.remove(id);order.send(r);}else g.pending.put(id,order);}
        }
        default -> {return "invalid";}
        }
        g.revision++;TownSaveData.get(level).setDirty();return null;
    }
    private ListTag rows(){
        var list=new ListTag();
        for(var s:squads.values()){var row=new CompoundTag();row.putUUID("Id",s.id);row.putString("Name",s.name);
            row.putBoolean("Night",s.night);if(s.plan!=null)row.putUUID("Plan",s.plan);
            var ids=new ListTag();for(UUID id:s.members){var m=new CompoundTag();m.putUUID("Id",id);ids.add(m);}row.put("Members",ids);list.add(row);}
        return list;
    }
    public static void snapshot(ServerLevel level,Town town,CompoundTag root){
        var g=town.squads();root.putLong("SquadRevision",g.revision);root.put("Squads",g.rows());
        var directory=TownResidentDirectory.get(level);
        var roster=new LinkedHashMap<UUID,CompoundTag>();
        var known=new LinkedHashSet<UUID>();
        var cached=directory.warriors(town.id());
        var skins=new HashMap<UUID,String>();
        for(var w:cached){known.add(w.id());skins.put(w.id(),w.skin());}
        known.addAll(g.membership.keySet());
        for(UUID id:known){var row=new CompoundTag();row.putUUID("Id",id);row.putString("Name",directory.warriorName(id));
            var s=g.membership.get(id);if(s!=null){row.putUUID("Squad",s.id);row.putBoolean("Night",s.night);}
            Resident live=level.getEntity(id) instanceof Resident r&&r.getIdentity().profession()==ProfessionType.WARRIOR?r:null;
            if(live!=null)row.putInt("Entity",live.getId());
            String skin=live==null?"":live.getSkinId();
            if(skin==null||skin.isEmpty())skin=skins.getOrDefault(id,"");
            row.putString("Skin",skin);
            if(live!=null)row.putInt("Combat",SkillTiers.levelOf(live.getGrowth().skillXp(SkillType.COMBAT)));
            roster.put(id,row);}
        for(Tag item:root.getList("Residents",Tag.TAG_COMPOUND)){var row=(CompoundTag)item;if(!row.hasUUID("Id"))continue;
            var id=row.getUUID("Id");var s=g.membership.get(id);if(s!=null){row.putUUID("Squad",s.id);row.putBoolean("Night",s.night);}
            String face=level.getEntity(id) instanceof Resident live ? live.getSkinId() : "";
            row.putString("Skin",face==null || face.isEmpty()?skins.getOrDefault(id,""):face);
            if(level.getEntity(id) instanceof Resident r&&r.getIdentity().profession()==ProfessionType.WARRIOR){
                row.putString("DutyState",com.bmf.bmfstown.entity.WarriorDuty.mobilized(r)?"mobilized":r.getWorkMode()==WorkMode.FOLLOW?"follow":r.isSleeping()?"sleep":com.bmf.bmfstown.entity.WarriorDuty.scheduled(r)?"duty":"off");
                row.putString("Mode",switch(r.getWorkMode()){case FOLLOW->"follow";case GUARD_POST->"post";default->"patrol";});
                var card=new CompoundTag();card.putUUID("Id",id);card.putString("Name",row.getString("Name"));card.putBoolean("Loaded",true);
                if(s!=null){card.putUUID("Squad",s.id);card.putBoolean("Night",s.night);}
                card.putString("Mode",row.getString("Mode"));card.putString("DutyState",row.getString("DutyState"));
                card.putInt("Entity",r.getId());
                String skin=r.getSkinId();
                if(skin==null||skin.isEmpty())skin=skins.getOrDefault(id,"");
                card.putString("Skin",skin);
                card.putInt("Combat",SkillTiers.levelOf(r.getGrowth().skillXp(SkillType.COMBAT)));
                roster.put(id,card);
            }}
        var cards=new ListTag();roster.values().stream().sorted(Comparator.comparing(c -> c.getString("Name")))
            .forEach(cards::add);root.put("Warriors",cards);
    }
    CompoundTag save(){var tag=new CompoundTag();tag.putLong("Revision",revision);tag.putLong("LastHandover",lastHandover);tag.put("Rows",rows());
        var orders=new ListTag();pending.forEach((id,o)->{var row=new CompoundTag();row.putUUID("Id",id);row.putString("Mode",o.mode.name());
            if(o.follow!=null)row.putUUID("Follow",o.follow);if(o.post!=null)row.putLong("Post",o.post.asLong());orders.add(row);});tag.put("Pending",orders);return tag;}
    void read(CompoundTag tag){
        revision=tag.getLong("Revision");lastHandover=tag.contains("LastHandover",Tag.TAG_LONG)?tag.getLong("LastHandover"):Long.MIN_VALUE;squads.clear();membership.clear();pending.clear();
        for(Tag item:tag.getList("Rows",Tag.TAG_COMPOUND)){var row=(CompoundTag)item;if(!row.hasUUID("Id"))continue;
            var s=new Squad(row.getUUID("Id"),row.getString("Name"),row.getBoolean("Night"));if(squads.putIfAbsent(s.id,s)!=null)continue;
            if(row.hasUUID("Plan"))s.plan=row.getUUID("Plan");
            for(Tag it:row.getList("Members",Tag.TAG_COMPOUND)){var m=(CompoundTag)it;if(m.hasUUID("Id")&&membership.putIfAbsent(m.getUUID("Id"),s)==null)s.members.add(m.getUUID("Id"));}}
        for(Tag it:tag.getList("Pending",Tag.TAG_COMPOUND)){var row=(CompoundTag)it;if(!row.hasUUID("Id"))continue;
            var id=row.getUUID("Id");switch(row.getString("Mode")){case "NONE"->pending.put(id,new Order(WorkMode.NONE,null,null));
                case "FOLLOW"->{if(row.hasUUID("Follow"))pending.put(id,new Order(WorkMode.FOLLOW,row.getUUID("Follow"),null));}
                case "GUARD_POST"->{if(row.contains("Post",Tag.TAG_LONG))pending.put(id,new Order(WorkMode.GUARD_POST,null,BlockPos.of(row.getLong("Post"))));}}}
    }
}
