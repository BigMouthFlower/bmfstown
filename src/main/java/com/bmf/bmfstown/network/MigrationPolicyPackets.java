package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.town.*;
import io.netty.buffer.ByteBuf;
import java.util.*;
import javax.annotation.Nullable;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.*;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/** The bulletin board and handbook edit the same town policy. Grants live only for the current login. */
public final class MigrationPolicyPackets {
    private MigrationPolicyPackets() {}
    public static final byte OPEN=0, REFRESH=1, SAVE=2, CLOSE=3;
    public static final byte CURRENT=0, SAVED=1, CHANGED=2, DENIED=3, INVALID=4;
    public static final UUID NONE=new UUID(0,0);
    private record Grant(UUID town, UUID window, UUID token) {}
    private static final Map<ServerPlayer,Grant> grants=new WeakHashMap<>();
    // Town and connection lifetimes bound the caches; grants never survive a server restart.
    private static final Map<Town,UUID> revisions=new WeakHashMap<>();
    private static <T extends CustomPacketPayload> CustomPacketPayload.Type<T> type(String path) {
        return new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID,path));
    }
    public record Action(byte op, UUID town, UUID window, UUID token, UUID revision,
                         boolean enabled, int threshold) implements CustomPacketPayload {
        static final Type<Action> TYPE=MigrationPolicyPackets.type("migration_policy_action");
        static final StreamCodec<ByteBuf,Action> CODEC=StreamCodec.of((b,a)->{
            b.writeByte(a.op); UUIDUtil.STREAM_CODEC.encode(b,a.town); UUIDUtil.STREAM_CODEC.encode(b,a.window);
            UUIDUtil.STREAM_CODEC.encode(b,a.token); UUIDUtil.STREAM_CODEC.encode(b,a.revision);
            b.writeBoolean(a.enabled); b.writeInt(a.threshold);
        },b->new Action(b.readByte(),UUIDUtil.STREAM_CODEC.decode(b),UUIDUtil.STREAM_CODEC.decode(b),
                UUIDUtil.STREAM_CODEC.decode(b),UUIDUtil.STREAM_CODEC.decode(b),b.readBoolean(),b.readInt()));
        @Override public Type<Action> type(){return TYPE;}
    }
    public record View(byte result, UUID town, UUID window, UUID token, UUID revision,
                       String name, int population, boolean enabled, int threshold) implements CustomPacketPayload {
        static final Type<View> TYPE=MigrationPolicyPackets.type("migration_policy_view");
        static final StreamCodec<ByteBuf,View> CODEC=StreamCodec.of((b,v)->{
            b.writeByte(v.result); UUIDUtil.STREAM_CODEC.encode(b,v.town); UUIDUtil.STREAM_CODEC.encode(b,v.window);
            UUIDUtil.STREAM_CODEC.encode(b,v.token); UUIDUtil.STREAM_CODEC.encode(b,v.revision);
            ByteBufCodecs.STRING_UTF8.encode(b,v.name); b.writeInt(v.population); b.writeBoolean(v.enabled); b.writeInt(v.threshold);
        },b->new View(b.readByte(),UUIDUtil.STREAM_CODEC.decode(b),UUIDUtil.STREAM_CODEC.decode(b),
                UUIDUtil.STREAM_CODEC.decode(b),UUIDUtil.STREAM_CODEC.decode(b),ByteBufCodecs.STRING_UTF8.decode(b),
                b.readInt(),b.readBoolean(),b.readInt()));
        @Override public Type<View> type(){return TYPE;}
    }
    static void register(PayloadRegistrar r) {
        r.playToServer(Action.TYPE, Action.CODEC, (a,c)->c.enqueueWork(()->{
            if(c.player() instanceof ServerPlayer p) {
                View v=reply(p,a);
                if(v!=null) PacketDistributor.sendToPlayer(p,v);
            }
        }));
        r.playToClient(View.TYPE,View.CODEC,(v,c)->c.enqueueWork(()->com.bmf.bmfstown.client.MigrationPolicyScreen.accept(v)));
    }
    /** No town details are returned on rejection, including legacy empty-roster reader access. */
    private static View denied(Action a) {
        return new View(DENIED,a.town,a.window,NONE,NONE,"",0,false,0);
    }
    @Nullable public static View reply(ServerPlayer p, Action a) {
        Grant g=grants.get(p);
        if(a.op==CLOSE) {
            if(g!=null && g.town.equals(a.town) && g.window.equals(a.window)) grants.remove(p);
            return null;
        }
        Town t=TownSaveData.get(p.serverLevel()).findTown(a.town);
        if(t==null || !t.members().containsKey(p.getUUID())) {
            if(g!=null && g.town.equals(a.town)) grants.remove(p);
            return denied(a);
        }
        if(a.op==OPEN) {
            g=new Grant(t.id(),a.window,UUID.randomUUID()); grants.put(p,g);
        } else if(g==null || !g.town.equals(a.town) || !g.window.equals(a.window) || !g.token.equals(a.token)
                || (a.op!=SAVE && a.op!=REFRESH)) return denied(a);
        var state=WandererState.get(p.serverLevel());
        UUID version=revisions.computeIfAbsent(t,k->UUID.randomUUID());
        byte result=CURRENT;
        if(a.op==SAVE) {
            if(a.threshold<0) result=INVALID;
            else if(!version.equals(a.revision)) result=CHANGED;
            else {
                if(state.isEnabled(t.id())!=a.enabled || state.threshold(t.id())!=a.threshold) {
                    state.setEnabled(t.id(),a.enabled); state.setThreshold(t.id(),a.threshold);
                    version=UUID.randomUUID(); revisions.put(t,version);
                }
                result=SAVED;
            }
        }
        return new View(result,t.id(),a.window,g.token,version,t.name(),
                TownResidentDirectory.get(p.serverLevel()).population(t.id()).residents(),
                state.isEnabled(t.id()),state.threshold(t.id()));
    }
}
