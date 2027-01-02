package com.bmf.bmfstown.notice;

import com.bmf.bmfstown.entity.JobKit;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.menu.ResidentMenu;
import com.bmf.bmfstown.menu.ResidentMenuProvider;
import com.bmf.bmfstown.network.ModNetworking;
import com.bmf.bmfstown.town.Building;
import com.bmf.bmfstown.town.GuideCatalog;
import com.bmf.bmfstown.town.GuideCollection;
import com.bmf.bmfstown.town.GuideProgress;
import com.bmf.bmfstown.town.HostileEncounters;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import com.bmf.bmfstown.town.TownZone;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** 点击通知链接时的服务端重验与受权打开。不借用姓名搜索或任意命令，不泄露隐藏坐标。 */
public final class NoticeActions {
    private NoticeActions() {}

    @Nullable
    public static NoticeNode linkAt(NoticeNode root, int index) {
        if (root == null || index < 0) return null;
        int[] counter = {0};
        return find(root, index, counter);
    }

    private static NoticeNode find(NoticeNode node, int index, int[] counter) {
        if (node.isLink()) {
            if (counter[0] == index) return node;
            counter[0]++;
            return null;
        }
        for (NoticeNode child : node.children()) {
            NoticeNode hit = find(child, index, counter);
            if (hit != null) return hit;
        }
        return null;
    }

    public static int linkCount(NoticeNode root) {
        if (root == null) return 0;
        if (root.isLink()) return 1;
        int n = 0;
        for (NoticeNode child : root.children()) n += linkCount(child);
        return n;
    }

    private static NoticePackets.FeedbackPayload fail(long id, int arg, String key) {
        return new NoticePackets.FeedbackPayload(id, arg, false, NoticeNode.trans(key), null);
    }

    private static NoticeStore.PlayerNotices mine(ServerPlayer player) {
        return NoticeStore.get(player.serverLevel()).peek(player.getUUID());
    }

    private static NoticeRecord record(ServerPlayer player, long noticeId) {
        NoticeStore.PlayerNotices pn = mine(player);
        if (pn == null) return null;
        NoticeRecord r = pn.find(noticeId);
        return r != null && NoticeCenter.visible(r, player) ? r : null;
    }

    public static NoticePackets.FeedbackPayload activate(ServerPlayer player, long noticeId, int argIndex) {
        NoticeRecord record = record(player, noticeId);
        if (record == null) return fail(noticeId, argIndex, "notice.bmfstown.action.unavailable");
        // 点链接也标记该条已读（与点击行同一规则）。
        NoticeCenter.markReadNow(player, noticeId);
        if (record.stale()) return fail(noticeId, argIndex, "notice.bmfstown.action.stale");
        NoticeNode link = linkAt(record.text, argIndex);
        if (link == null || link.linkType() == null) {
            return fail(noticeId, argIndex, "notice.bmfstown.action.unavailable");
        }
        ServerLevel level = player.serverLevel();
        return switch (link.linkType()) {
            case RESIDENT -> openResident(player, level, noticeId, argIndex, link);
            case TOWN -> openTown(player, level, noticeId, argIndex, link);
            case LOCATION, BUILDING, ZONE -> activateWaypoint(player, level, noticeId, argIndex, link);
            case ITEM -> itemSummary(player, level, noticeId, argIndex, link, record);
            case ORDER -> openOrder(player, level, noticeId, argIndex, link);
            case KNOWLEDGE -> openKnowledge(player, level, noticeId, argIndex, link);
            case FOREIGN -> openForeign(player, level, noticeId, argIndex, link);
        };
    }

    private static NoticePackets.FeedbackPayload openResident(ServerPlayer player, ServerLevel level,
                                                             long noticeId, int argIndex, NoticeNode link) {
        UUID id = link.refA();
        Resident resident = null;
        if (id != null) {
            for (ServerLevel dim : level.getServer().getAllLevels()) {
                if (dim.getEntity(id) instanceof Resident found) {
                    resident = found;
                    break;
                }
            }
        }
        if (resident == null || !resident.isAlive() || resident.isRemoved()) {
            if (id != null) NoticeCenter.staleTarget(level, id);
            return fail(noticeId, argIndex, "notice.bmfstown.action.target_gone");
        }
        if (HostileEncounters.managedActor(resident) || player.isSpectator()) {
            return fail(noticeId, argIndex, "notice.bmfstown.action.unavailable");
        }
        var identity = resident.getIdentity();
        UUID townId = identity.isForeignVisitor() ? identity.foreignHostTownId() : identity.townId();
        Town town = townId == null ? null : TownSaveData.get(level).findTown(townId);
        boolean remote = town != null
                && town.dimension().equals(level.dimension().location().toString())
                && town.canManage(player);
        boolean near = resident.level() == level && player.isCloseEnough(resident, 8.0D);
        if (!remote && !near) {
            return fail(noticeId, argIndex, "notice.bmfstown.action.need_manage_or_near");
        }
        boolean fromHandbook = remote;
        final Resident openedResident = resident;
        // 不写手册回跳模式：通知屏不是手册页，客户端用 mode 0 打开，关闭时按通知返回恢复原屏。
        var opened = player.openMenu(new ResidentMenuProvider(openedResident, fromHandbook), buf -> {
            buf.writeVarInt(openedResident.getId());
            buf.writeBoolean(fromHandbook);
        });
        if (opened.isPresent()) {
            ResidentMenu.pushEfficiencyFor(player, openedResident);
            ModNetworking.playMoodSync(player, openedResident);
        }
        return new NoticePackets.FeedbackPayload(noticeId, argIndex, true, null, null);
    }

    private static NoticePackets.FeedbackPayload openTown(ServerPlayer player, ServerLevel level,
                                                          long noticeId, int argIndex, NoticeNode link) {
        Town town = link.refA() == null ? null : TownSaveData.get(level).findTown(link.refA());
        if (town == null) return fail(noticeId, argIndex, "notice.bmfstown.action.target_gone");
        if (!town.canManage(player)) return fail(noticeId, argIndex, "notice.bmfstown.action.need_management");
        return new NoticePackets.FeedbackPayload(noticeId, argIndex, true, null, null);
    }

    private static NoticePackets.FeedbackPayload openKnowledge(ServerPlayer player, ServerLevel level,
                                                               long noticeId, int argIndex, NoticeNode link) {
        String entryId = link.extra();
        if (entryId == null || entryId.isEmpty()) {
            return new NoticePackets.FeedbackPayload(noticeId, argIndex, true, null, null);
        }
        boolean allowed = false;
        if (GuideCatalog.entry(entryId) != null) {
            GuideCatalog.Entry entry = GuideCatalog.entry(entryId);
            allowed = entry.tier() == GuideCatalog.Tier.BASIC
                    || GuideProgress.get(level).player(player.getUUID()).discovered().contains(entryId)
                    || GuideCollection.entry(entryId) != null
                    && GuideProgress.get(level).player(player.getUUID()).discovered().contains(entryId);
        } else if (GuideCollection.entry(entryId) != null) {
            allowed = GuideProgress.get(level).player(player.getUUID()).discovered().contains(entryId);
        }
        if (!allowed) return fail(noticeId, argIndex, "notice.bmfstown.action.not_discovered");
        return new NoticePackets.FeedbackPayload(noticeId, argIndex, true, null, null);
    }

    private static NoticePackets.FeedbackPayload activateWaypoint(ServerPlayer player, ServerLevel level,
                                                                  long noticeId, int argIndex, NoticeNode link) {
        UUID token = UUID.randomUUID();
        NoticePackets.Waypoint wp = waypoint(player, noticeId, argIndex, token);
        if (wp == null) return fail(noticeId, argIndex, waypointFailure(player, noticeId, argIndex));
        return new NoticePackets.FeedbackPayload(noticeId, argIndex, true, null, wp);
    }

    @Nullable
    private static NoticePackets.Waypoint waypoint(ServerPlayer player, long noticeId, int argIndex, UUID token) {
        NoticeRecord record = record(player, noticeId);
        if (record == null || record.stale()) return null;
        NoticeNode link = linkAt(record.text, argIndex);
        if (link == null || link.linkType() == null) return null;
        ServerLevel level = player.serverLevel();
        return switch (link.linkType()) {
            case LOCATION -> locationWaypoint(level, player, link, token);
            case BUILDING -> buildingWaypoint(level, player, link, token);
            case ZONE -> zoneWaypoint(level, player, link, token);
            case RESIDENT -> residentWaypoint(level, player, link, token);
            default -> null;
        };
    }

    public static NoticePackets.WaypointResultPayload recheckWaypoint(ServerPlayer player, UUID token,
                                                                       long noticeId, int argIndex) {
        NoticePackets.Waypoint wp = waypoint(player, noticeId, argIndex, token);
        return wp == null ? new NoticePackets.WaypointResultPayload(token, false, null)
                : new NoticePackets.WaypointResultPayload(token, true, wp);
    }

    private static String waypointFailure(ServerPlayer player, long noticeId, int argIndex) {
        NoticeRecord record = record(player, noticeId);
        if (record == null || record.stale()) return "notice.bmfstown.action.unavailable";
        NoticeNode link = linkAt(record.text, argIndex);
        if (link == null) return "notice.bmfstown.action.unavailable";
        if (link.linkType() == NoticeNode.LinkType.RESIDENT) {
            return "notice.bmfstown.action.target_gone";
        }
        Town town = findTown(player.serverLevel(), link);
        if (town == null) return "notice.bmfstown.action.target_gone";
        if (!town.dimension().equals(player.serverLevel().dimension().location().toString())) {
            return "notice.bmfstown.action.other_dimension";
        }
        if (!town.canManage(player.serverLevel(), player.getUUID())) {
            return "notice.bmfstown.action.need_management";
        }
        return "notice.bmfstown.action.target_gone";
    }

    private static @Nullable Town findTown(ServerLevel level, NoticeNode link) {
        if (link == null) return null;
        UUID townId = switch (link.linkType()) {
            case BUILDING, ZONE, ORDER -> link.refB() != null ? link.refB() : null;
            case LOCATION -> link.refA();
            default -> null;
        };
        return townId == null ? null : TownSaveData.get(level).findTown(townId);
    }

    private static NoticePackets.Waypoint locationWaypoint(ServerLevel level, ServerPlayer player, NoticeNode link, UUID token) {
        Town town = findTown(level, link);
        if (town == null || !town.dimension().equals(level.dimension().location().toString())
                || !town.canManage(level, player.getUUID())) return null;
        String[] parts = link.extra().split("\\|");
        if (parts.length != 4) return null;
        try {
            String dim = parts[0];
            if (!dim.equals(level.dimension().location().toString())) return null;
            BlockPos pos = new BlockPos(Integer.parseInt(parts[1]), Integer.parseInt(parts[2]), Integer.parseInt(parts[3]));
            return new NoticePackets.Waypoint(token, dim, pos, pos, label(link));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static NoticePackets.Waypoint buildingWaypoint(ServerLevel level, ServerPlayer player, NoticeNode link, UUID token) {
        Town town = findTown(level, link);
        if (town == null || !town.dimension().equals(level.dimension().location().toString())
                || !town.canManage(level, player.getUUID())) return null;
        for (Building b : town.buildings()) {
            if (b.id().equals(link.refA())) {
                return new NoticePackets.Waypoint(token, level.dimension().location().toString(),
                        b.shape().min(), b.shape().max(), b.name());
            }
        }
        return null;
    }

    private static NoticePackets.Waypoint zoneWaypoint(ServerLevel level, ServerPlayer player, NoticeNode link, UUID token) {
        Town town = findTown(level, link);
        if (town == null || !town.dimension().equals(level.dimension().location().toString())
                || !town.canManage(level, player.getUUID())) return null;
        for (TownZone z : town.allZones()) {
            if (z.id().equals(link.refA())) {
                return new NoticePackets.Waypoint(token, level.dimension().location().toString(),
                        z.min(), z.max(), z.name());
            }
        }
        return null;
    }

    private static NoticePackets.Waypoint residentWaypoint(ServerLevel level, ServerPlayer player, NoticeNode link, UUID token) {
        UUID id = link.refA();
        if (id == null) return null;
        Resident resident = null;
        for (ServerLevel dim : level.getServer().getAllLevels()) {
            if (dim.getEntity(id) instanceof Resident found) {
                resident = found;
                break;
            }
        }
        if (resident == null || !resident.isAlive() || resident.isRemoved() || resident.isInvisibleTo(player)) return null;
        UUID townId = resident.getIdentity().townId();
        Town town = townId == null ? null : TownSaveData.get(level).findTown(townId);
        if (town == null || !town.canManage(player)) return null;
        BlockPos pos = resident.blockPosition();
        return new NoticePackets.Waypoint(token, resident.level().dimension().location().toString(),
                pos, pos, resident.getName().getString());
    }

    private static String label(NoticeNode link) {
        if (!link.key().isEmpty() && link.text().isEmpty()) return link.key();
        return link.text().isEmpty() ? link.key() : link.text();
    }

    private static NoticePackets.FeedbackPayload itemSummary(ServerPlayer player, ServerLevel level,
                                                             long noticeId, int argIndex, NoticeNode link,
                                                             NoticeRecord record) {
        String itemId = link.extra();
        var rl = net.minecraft.resources.ResourceLocation.tryParse(itemId == null ? "" : itemId);
        if (rl == null) return fail(noticeId, argIndex, "notice.bmfstown.action.target_gone");
        Item item = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(rl);
        if (item == Items.AIR) return fail(noticeId, argIndex, "notice.bmfstown.action.target_gone");
        NoticeNode itemNode = NoticeNode.item(itemId, new ItemStack(item).getDescriptionId(), new ItemStack(item).getHoverName().getString());
        Town town = record.scopeTown == null ? null : TownSaveData.get(level).findTown(record.scopeTown);
        if (town == null) {
            NoticeNode msg = NoticeNode.trans("notice.bmfstown.action.item_no_town", itemNode);
            return new NoticePackets.FeedbackPayload(noticeId, argIndex, true, msg, null);
        }
        if (!town.canManage(player)) return fail(noticeId, argIndex, "notice.bmfstown.action.need_management");
        if (!town.dimension().equals(level.dimension().location().toString())) {
            return fail(noticeId, argIndex, "notice.bmfstown.action.other_dimension");
        }
        int count = 0;
        int unknown = 0;
        int scanned = 0;
        for (long packed : town.workshop().containers) {
            if (scanned++ >= 128) break;
            BlockPos pos = BlockPos.of(packed);
            if (!level.hasChunkAt(pos)) {
                unknown++;
                continue;
            }
            Container box = JobKit.containerAt(level, pos);
            if (box == null) {
                unknown++;
                continue;
            }
            for (int i = 0; i < box.getContainerSize(); i++) {
                ItemStack stack = box.getItem(i);
                if (!stack.isEmpty() && stack.is(item)) count += stack.getCount();
            }
        }
        NoticeNode msg = NoticeNode.trans("notice.bmfstown.action.item_stock", itemNode, count,
                unknown > 0 ? NoticeNode.trans("notice.bmfstown.action.unknown_boxes", unknown) : NoticeNode.empty());
        return new NoticePackets.FeedbackPayload(noticeId, argIndex, true, msg, null);
    }

    private static NoticePackets.FeedbackPayload openOrder(ServerPlayer player, ServerLevel level,
                                                            long noticeId, int argIndex, NoticeNode link) {
        Town town = link.refB() == null ? null : TownSaveData.get(level).findTown(link.refB());
        if (town == null) return fail(noticeId, argIndex, "notice.bmfstown.action.target_gone");
        if (!town.canManage(player)) return fail(noticeId, argIndex, "notice.bmfstown.action.need_management");
        if (!town.dimension().equals(level.dimension().location().toString())) {
            return fail(noticeId, argIndex, "notice.bmfstown.action.other_dimension");
        }
        var order = com.bmf.bmfstown.town.TownProduction.get(level).find(town.id(), link.refA());
        if (order == null) {
            NoticeCenter.staleTarget(level, link.refA());
            return fail(noticeId, argIndex, "notice.bmfstown.action.target_gone");
        }
        // 客户端据此直接打开生产页并定位该订单；后续操作仍由生产协议按会话与权限重验。
        return new NoticePackets.FeedbackPayload(noticeId, argIndex, true, null, null);
    }

    private static NoticePackets.FeedbackPayload openForeign(ServerPlayer player, ServerLevel level,
                                                              long noticeId, int argIndex, NoticeNode link) {
        Town host = link.refB() == null ? null : TownSaveData.get(level).findTown(link.refB());
        if (host == null) return fail(noticeId, argIndex, "notice.bmfstown.action.target_gone");
        if (!host.canManage(player)) return fail(noticeId, argIndex, "notice.bmfstown.action.need_management");
        UUID faction = link.refA();
        if (faction == null) return fail(noticeId, argIndex, "notice.bmfstown.action.target_gone");
        var location = net.minecraft.resources.ResourceLocation.tryParse(host.dimension());
        var world = location == null ? null : level.getServer().getLevel(
                net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION, location));
        if (world == null) return fail(noticeId, argIndex, "notice.bmfstown.action.target_gone");
        var page = com.bmf.bmfstown.town.ForeignDiplomacy.detail(world, host, true, faction, 0);
        if (page == null || page.totalPages() <= 0) {
            return fail(noticeId, argIndex, "notice.bmfstown.action.foreign_unknown");
        }
        return new NoticePackets.FeedbackPayload(noticeId, argIndex, true, null, null);
    }
}
