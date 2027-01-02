package com.bmf.bmfstown.client;

import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.network.ModNetworking;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.level.Level;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

import java.lang.ref.WeakReference;
import java.util.UUID;

/**
 * Return ticket for a child of a resident inventory. Never retain a closed menu or
 * move carried stacks ourselves. The server opens a new menu with the original access mode.
 */
@EventBusSubscriber(modid = com.bmf.bmfstown.BmfTown.MOD_ID, value = Dist.CLIENT)
public final class ResidentReturn {
    public interface Source {
        ResidentReturn residentReturn();
    }

    private final Level level;
    private final int entity;
    private final UUID identity;
    final int mode;
    final int page;
    final int workScroll;
    final int perkScroll;
    final int expanded;
    /** Only restores this paper's viewport, never grants access to a menu or a resident. */
    final int paperScrollX;
    final int paperScrollY;
    final ResidentPicker picker;

    ResidentReturn(Resident resident, int mode, int page, int workScroll,
                   int perkScroll, int expanded, ResidentPicker picker) {
        this(resident, mode, page, workScroll, perkScroll, expanded, picker, 0, 0);
    }

    ResidentReturn(Resident resident, int mode, int page, int workScroll,
                   int perkScroll, int expanded, ResidentPicker picker, int paperScrollX, int paperScrollY) {
        this.paperScrollX = paperScrollX;
        this.paperScrollY = paperScrollY;
        this.level = resident.level();
        this.entity = resident.getId();
        this.identity = resident.getUUID();
        this.mode = mode;
        this.page = page;
        this.workScroll = workScroll;
        this.perkScroll = perkScroll;
        this.expanded = expanded;
        this.picker = picker;
    }

    /** One outstanding hand-off, not a history. A weak reference cannot retain a world on disconnect. */
    private record Pending(WeakReference<Screen> source, WeakReference<Level> level,
                           int entity, UUID identity, int mode, long deadline) {}
    private static Pending pending;

    // Reusing the existing protocol: a reply has an entity and mode, but no nonce.
    // Drop the old expectation only on an explicit fresh open of that same path.
    static void manualOpen(int entityId, int mode) {
        if (pending != null && pending.entity == entityId && pending.mode == mode) pending = null;
        com.bmf.bmfstown.client.notice.ClientNotices.clearResidentNoticeReturn();
    }

    @SubscribeEvent
    public static void interact(PlayerInteractEvent.EntityInteract event) {
        if (event.getLevel().isClientSide() && event.getTarget() instanceof Resident target
                && event.getEntity() == Minecraft.getInstance().player) manualOpen(target.getId(), 0);
    }

    @SubscribeEvent
    public static void disconnect(ClientPlayerNetworkEvent.LoggingOut event) {
        pending = null;
    }

    public void reopen(Screen child) {
        request(child, level, entity, identity, mode);
    }

    /** Abandon this screen's unanswered ticket but keep a tombstone so a late reply cannot reopen. */
    static void abandon(Screen child) {
        Pending ticket = pending;
        if (child == null || ticket == null || ticket.source.get() != child) return;
        pending = new Pending(new WeakReference<>(null), ticket.level, ticket.entity,
                ticket.identity, ticket.mode, ticket.deadline);
    }

    /** True while this screen's reopen ticket is still waiting for a reply; abandons it on timeout. */
    static boolean awaiting(Screen child) {
        Pending ticket = pending;
        if (child == null || ticket == null || ticket.source.get() != child) return false;
        if (Util.getMillis() <= ticket.deadline) return true;
        abandon(child);
        return false;
    }

    static void inspect(GuardDesk desk, Resident target) {
        com.bmf.bmfstown.client.notice.ClientNotices.clearResidentNoticeReturn();
        request(desk, target.level(), target.getId(), target.getUUID(), 1);
    }

    static void inspect(ResidentPicker picker, int entity, int mode) {
        com.bmf.bmfstown.client.notice.ClientNotices.clearResidentNoticeReturn();
        Minecraft game = Minecraft.getInstance();
        if (game.level != null && game.level.getEntity(entity) instanceof Resident target) {
            request(picker, game.level, entity, target.getUUID(), mode);
        }
    }

    private static void request(Screen source, Level level, int entity, UUID id, int mode) {
        Minecraft game = Minecraft.getInstance();
        if (source == null || game.screen != source) return;
        if (game.player == null || game.level == null) return;
        if (game.level != level
                || !(level.getEntity(entity) instanceof Resident resident)
                || !resident.isAlive() || !resident.getUUID().equals(id)) {
            game.setScreen(null);
            return;
        }
        long now = Util.getMillis();
        if (pending != null && pending.source.get() == source && now < pending.deadline) return;
        pending = new Pending(new WeakReference<>(source), new WeakReference<>(level),
                entity, id, mode, now + 5000);
        ModNetworking.sendToServer(new ModNetworking.OpenResidentFromHandbookPayload(entity, mode));
    }

    /** NeoForge builds the new screen before replacing Minecraft.screen. */
    enum Claim { NONE, RETURN, INSPECT, SQUAD, STALE }

    static Claim take(Resident resident, int mode) {
        Pending ticket = pending;
        if (ticket == null || mode != ticket.mode || resident != null && resident.getId() != ticket.entity) {
            // Only the current book page may initiate mode 1. The two selectors always
            // create tickets, so an unmatched reply there cannot be a legitimate new open.
            if (mode == 1) return resident != null && TownHandbookClient.claimResident(resident.getId())
                    ? Claim.NONE : Claim.STALE;
            if (mode == 2 || mode == 4) return Claim.STALE;
            return Claim.NONE;
        }
        Minecraft game = Minecraft.getInstance();
        // A late matching packet is *not* a new right click. An explicit new click clears
        // this ticket first, and unrelated opens never consume it.
        if (ticket.level.get() != game.level || Util.getMillis() > ticket.deadline) {
            pending = null;
            return Claim.STALE;
        }
        pending = null;
        Screen owner = ticket.source.get();
        if (owner == null || owner != game.screen || resident == null
                || !resident.getUUID().equals(ticket.identity)) return Claim.STALE;
        if (owner instanceof GuardDesk && mode == 1) return Claim.SQUAD;
        if (!(owner instanceof Source source)) return Claim.STALE;
        ResidentReturn back = source.residentReturn();
        if (back != null && back.entity == ticket.entity && back.identity.equals(ticket.identity)
                && back.level == game.level && back.mode == mode) return Claim.RETURN;
        return owner instanceof ResidentPicker ? Claim.INSPECT : Claim.STALE;
    }
}
