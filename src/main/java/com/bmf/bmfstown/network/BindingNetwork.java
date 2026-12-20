package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.book.BookBinding;
import com.bmf.bmfstown.book.BindingOrders;
import com.bmf.bmfstown.book.ScholarPlans;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.menu.ResidentMenu;
import com.bmf.bmfstown.town.Town;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

public final class BindingNetwork {
    private BindingNetwork() {}

    public record Request(CompoundTag data) implements CustomPacketPayload {
        static final Type<Request> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "binding_request"));
        public Type<Request> type() { return TYPE; }
    }
    public record View(CompoundTag data) implements CustomPacketPayload {
        static final Type<View> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "binding_view"));
        public Type<View> type() { return TYPE; }
    }

    static void register(PayloadRegistrar registrar) {
        registrar.playToServer(Request.TYPE, ByteBufCodecs.COMPOUND_TAG.map(Request::new, Request::data),
                (message, ctx) -> ctx.enqueueWork(() -> {
                    if (ctx.player() instanceof ServerPlayer p) handle(p, message.data());
                }));
        registrar.playToClient(View.TYPE, ByteBufCodecs.COMPOUND_TAG.map(View::new, View::data),
                (message, ctx) -> ctx.enqueueWork(() -> {
                    CompoundTag tag = message.data();
                    if (tag.contains("WorkReason")) {
                        com.bmf.bmfstown.client.WorkReasons.receive(tag);
                        return;
                    }
                    com.bmf.bmfstown.client.BindingScreen.receive(tag.getInt("Handle"), tag.getBoolean("Personal"), tag);
                }));
    }

    public static void send(int handle, boolean personal, CompoundTag request) {
        request.putInt("Handle", handle);
        request.putBoolean("Personal", personal);
        PacketDistributor.sendToServer(new Request(request));
    }

    private static void handle(ServerPlayer p, CompoundTag request) {
        int handle = request.getInt("Handle");
        boolean personal = request.getBoolean("Personal");
        if (!p.isAlive() || p.isSpectator() || !p.containerMenu.getCarried().isEmpty()) return;
        Town town;
        Resident scholar = null;
        if (personal) {
            if (!(p.containerMenu instanceof ResidentMenu menu) || !menu.stillValid(p)
                    || !(p.serverLevel().getEntity(handle) instanceof Resident r)
                    || r != menu.getResident() || !r.isAlive() || r.getProfession() != ProfessionType.SCHOLAR
                    || r.getIdentity().isForeignVisitor()) return;
            scholar = r;
            town = r.boundTown();
            if (town == null || !town.id().equals(r.getIdentity().townId())) return;
        } else {
            town = TownProductionNetwork.bindingTown(p, handle);
        }
        CompoundTag reply = new CompoundTag();
        String result = "permission";
        if (town != null && town.isMember(p.getUUID())) {
            String action = request.getString("Action");
            int material = request.getInt("Inlay");
            int theme = request.getInt("Theme");
            boolean task = action.equals("copy") || action.equals("write") || action.equals("stopCopy");
            boolean allowed = task || switch (action) {
                case "open", "cancel" -> true;
                case "claim" -> personal;
                case "rule", "order" -> request.contains("Inlay", 3)
                        && material >= (personal ? 0 : -1) && material < BookBinding.Inlay.values().length
                        && (action.equals("order") || !personal && theme > 0 && theme < BookBinding.Theme.values().length);
                default -> false;
            };
            if (!allowed) return;
            result = task ? ScholarPlans.submit(p, town, scholar, request, reply)
                    : action.equals("open") ? "ok" : BindingOrders.act(p, town, scholar, request);
            reply.merge(BindingOrders.view(p, town, scholar));
            if (!personal && "ok".equals(result) && (action.equals("order") || action.equals("rule"))) {
                var rows = reply.getList("Orders", net.minecraft.nbt.Tag.TAG_COMPOUND);
                // New orders append. Rules are unique by theme, including replacements.
                for (int i = rows.size() - 1; i >= 0; i--) {
                    CompoundTag row = rows.getCompound(i);
                    if (action.equals(row.getString("Type")) && (action.equals("order") || theme == row.getInt("Theme"))) {
                        reply.putString("SavedBinding", row.getString("Key"));
                        break;
                    }
                }
            }
        }
        reply.putString("Result", result);
        reply.putInt("Handle", handle);
        reply.putBoolean("Personal", personal);
        PacketDistributor.sendToPlayer(p, new View(reply));
    }
}
