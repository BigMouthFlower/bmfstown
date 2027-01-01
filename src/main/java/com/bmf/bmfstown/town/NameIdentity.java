package com.bmf.bmfstown.town;

import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.trade.CaravanTrade;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.network.chat.Component;

public enum NameIdentity {
    TOWN(0x9cf2bc), NEIGHBOR(0x94d6ff), GUEST(0xfff8dc), MERCHANT(0xffd263),
    WANDERER(0xd2d9df), MIGRANT(0xa4e4ec), UNBOUND(0xd2d9df), ENVOY(0xff7870), INVADER(0xff7870), UNKNOWN(-1);

    public final int color;
    NameIdentity(int color){this.color=color;}
    public Component description(){return Component.translatable("gui.bmfstown.name_identity."+name().toLowerCase(java.util.Locale.ROOT));}

    /** Derived for one viewer, never serialized into a character's history or name. */
    public static NameIdentity of(ServerPlayer viewer, LivingEntity actor){
        if(!(actor.level() instanceof ServerLevel level)||!actor.isAlive()||actor.isRemoved()||actor.isInvisibleTo(viewer))return UNKNOWN;
        if(HostileEncounters.managedActor(actor) && ForeignWorld.hostilityEnabled()){
            if(HostileEncounters.isDemandEnvoy(level,actor))return ENVOY;
            if(HostileEncounters.isRaider(actor))return INVADER;
        }
        if(!(actor instanceof Resident resident))return UNKNOWN;
        var identity=resident.getIdentity();
        var townId=identity.townId();
        if(townId!=null){
            var town=TownSaveData.get(level).findTown(townId);
            return town==null?UNKNOWN:town.members().containsKey(viewer.getUUID())?TOWN:NEIGHBOR;
        }
        if(Migrants.ticket(level,resident)!=null)return MIGRANT;
        if(identity.isForeignVisitor()){
            var host=ForeignVisits.host(resident);
            if(host==null)return UNKNOWN;
            return CaravanTrade.ownsCargo(level,resident,host)?MERCHANT:GUEST;
        }
        if(Migrants.marked(resident)||HostileEncounters.managedActor(actor))return UNKNOWN;
        return identity.isWanderer()?WANDERER:UNBOUND;
    }
}