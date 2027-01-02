package com.bmf.bmfstown.notice;

import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.network.RaidHudPackets;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownProduction;
import com.bmf.bmfstown.town.TownSaveData;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.contents.PlainTextContents;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.PotionContents;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 已有业务消息到通知类别/文本的映射。每个入口只在业务真实事件发生时调用一次；
 * 接收范围沿用原消息口径。
 */
public final class NoticeSources {
    private NoticeSources() {}

    /** 当前处于的阻塞原因；同一原因持续扫描刷新不算新的独立尝试。 */
    private static final Map<UUID, String> WORK_CURRENT = new ConcurrentHashMap<>();
    /** 订单已通知过的阻塞状态签名，相同状态重复上报不刷条。 */
    private static final Map<UUID, String> ORDER_BLOCK_STATE = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> HURT_AT = new ConcurrentHashMap<>();
    private static final Map<MinecraftServer, long[]> CALENDAR_STATE = new WeakHashMap<>();
    private static final Map<MinecraftServer, Map<UUID, RaidHudPackets.State>> RAID_STATES = new WeakHashMap<>();
    private static volatile Map<String, Item> itemsByKey;

    /** 物品/方块的本地化键 -> 物品，用于把缺料原因里的物品名做成结构化物品链接。 */
    private static Item itemByKey(String key) {
        Map<String, Item> map = itemsByKey;
        if (map == null) {
            Map<String, Item> built = new ConcurrentHashMap<>();
            for (Item item : BuiltInRegistries.ITEM) {
                if (item != Items.AIR) built.putIfAbsent(item.getDescriptionId(), item);
            }
            itemsByKey = map = built;
        }
        return map.get(key);
    }

    /** 把业务原因组件转成结构化节点，其中可识别的物品/方块名称升级为物品链接（显示文字不变）。 */
    public static NoticeNode linkified(Component component) {
        return linkified(component, 0);
    }

    private static NoticeNode linkified(Component component, int depth) {
        if (component == null || depth > 6) return NoticeNode.empty();
        List<NoticeNode> parts = new ArrayList<>();
        var contents = component.getContents();
        if (contents instanceof PlainTextContents literal) {
            if (!literal.text().isEmpty()) parts.add(NoticeNode.text(literal.text()));
        } else if (contents instanceof TranslatableContents trans) {
            Item item = trans.getArgs().length == 0 ? itemByKey(trans.getKey()) : null;
            if (item != null) {
                ResourceLocation id = BuiltInRegistries.ITEM.getKey(item);
                parts.add(NoticeNode.item(id.toString(), trans.getKey(), component.getString()));
            } else {
                List<NoticeNode> args = new ArrayList<>();
                for (Object arg : trans.getArgs()) {
                    if (arg instanceof Component inner) args.add(linkified(inner, depth + 1));
                    else if (arg instanceof Number n) args.add(NoticeNode.text(String.valueOf(n)));
                    else args.add(NoticeNode.text(String.valueOf(arg)));
                }
                parts.add(NoticeNode.trans(trans.getKey(), args.toArray(NoticeNode[]::new)));
            }
        } else {
            String raw = component.getString();
            if (!raw.isEmpty()) parts.add(NoticeNode.text(raw));
            return parts.size() == 1 ? parts.getFirst() : NoticeNode.seq(parts);
        }
        for (Component sibling : component.getSiblings()) parts.add(linkified(sibling, depth + 1));
        return parts.size() == 1 ? parts.getFirst() : NoticeNode.seq(parts);
    }

    // ---------------- 节点与稳定键 ----------------

    public static NoticeNode residentNode(Resident resident) {
        if (resident == null) return NoticeNode.text("");
        ProfessionType prof = resident.getIdentity().profession();
        String key = prof != null && prof.isReal() ? prof.displayName() : "";
        return NoticeNode.resident(resident.getUUID(), resident.getName().getString(), key);
    }

    public static NoticeNode townNode(Town town) {
        return town == null ? NoticeNode.text("") : NoticeNode.town(town.id(), town.name());
    }

    /**
     * 组件结构摘要：翻译键+参数+文本，不含样式，用作“原因与所缺对象”的稳定标识。
     * 数字参数（所缺数量等）归一为 #，数量变化不算新的阻塞原因，避免每 tick 误判为新尝试。
     */
    public static String canonical(Component component) {
        StringBuilder sb = new StringBuilder();
        appendCanonical(component, sb, 0);
        if (sb.length() > 220) sb.setLength(220);
        return sb.toString();
    }

    private static void appendCanonical(Component component, StringBuilder sb, int depth) {
        if (component == null || depth > 8) return;
        var contents = component.getContents();
        if (contents instanceof PlainTextContents plain) {
            sb.append(plain.text());
        } else if (contents instanceof TranslatableContents trans) {
            sb.append(trans.getKey()).append('(');
            for (Object arg : trans.getArgs()) {
                if (arg instanceof Component inner) appendCanonical(inner, sb, depth + 1);
                else if (arg instanceof Number) sb.append('#');
                else sb.append(arg);
                sb.append(',');
            }
            sb.append(')');
        } else {
            sb.append(component.getString());
        }
        for (Component sibling : component.getSiblings()) appendCanonical(sibling, sb, depth + 1);
    }

    // ---------------- 个人工作受阻（WorkReasons） ----------------

    public static void workBlocked(ServerLevel level, Resident resident, Component reason) {
        if (level == null || resident == null) return;
        if (reason == null || reason.getString().isBlank() || resident.isRemoved() || !resident.isAlive()) {
            workReset(resident);
            return;
        }
        UUID residentId = resident.getUUID();
        String canonical = canonical(reason);
        // 持续扫描中原因未变：仍是同一次阻塞，不构成新事件（每 tick/AI 扫描不刷条）。
        if (canonical.equals(WORK_CURRENT.get(residentId))) return;
        WORK_CURRENT.put(residentId, canonical);
        // 城镇事件按成员 UUID 分发：不看距离、维度、在场或在线，也无需现场听众。
        UUID townId = resident.getIdentity().isForeignVisitor() ? null : resident.getIdentity().townId();
        Town town = townId == null ? null : TownSaveData.get(level).findTown(townId);
        if (town == null) return;
        NoticeNode reasonNode = linkified(reason);
        NoticeNode text = NoticeNode.trans("notice.bmfstown.work.blocked", residentNode(resident), reasonNode);
        NoticeCenter.townEvent(level, town, NoticeCategory.PRODUCTION, text, reasonNode);
    }

    /** 工作结束/恢复时仅重置当前阻塞状态，不改写历史通知、不发送恢复通知。 */
    public static void workReset(Resident resident) {
        if (resident == null) return;
        WORK_CURRENT.remove(resident.getUUID());
    }

    /** 目标死亡/移除：清掉内存阻塞状态并把提及它的旧链接标为失效。 */
    public static void residentGone(ServerLevel level, Resident resident) {
        if (level == null || resident == null) return;
        UUID id = resident.getUUID();
        WORK_CURRENT.remove(id);
        HURT_AT.remove(id);
        NoticeCenter.staleTarget(level, id);
    }

    // ---------------- 城镇订单（TownProduction） ----------------

    private static String orderPrefix(UUID townId, UUID orderId) {
        return "order:" + townId + ":" + orderId + ":";
    }

    /** 订单产物显示名：保留兜底文本，同时存下客户端可本地化的翻译键。 */
    public record ProductName(String text, String key) {}

    private static String plainProductItemId(String product) {
        if (product == null) return "";
        String id = product;
        if (id.startsWith("farm|") || id.startsWith("cook|")) {
            int bar = id.indexOf('|');
            if (bar >= 0) id = id.substring(bar + 1);
        }
        return id;
    }

    private static ItemStack alchemyDisplayStack(String product) {
        String[] parts = product.split("\\|");
        if (parts.length != 3) return ItemStack.EMPTY;
        String potionMod = "none";
        String containerMod = "none";
        for (String part : parts[2].split("\\+")) {
            if (part.equals("long") || part.equals("strong")) potionMod = part;
            else if (part.equals("splash") || part.equals("lingering")) containerMod = part;
        }
        try {
            Holder<Potion> base = BuiltInRegistries.POTION.getHolder(ResourceLocation.parse(parts[1])).orElse(null);
            if (base == null) return ItemStack.EMPTY;
            Holder<Potion> finalP = base;
            if (potionMod.equals("long") || potionMod.equals("strong")) {
                ResourceLocation baseId = ResourceLocation.parse(parts[1]);
                ResourceLocation variant = ResourceLocation.fromNamespaceAndPath(
                        baseId.getNamespace(), baseId.getPath() + "_" + potionMod);
                Holder<Potion> h = BuiltInRegistries.POTION.getHolder(variant).orElse(null);
                if (h != null) finalP = h;
            }
            Item container = switch (containerMod) {
                case "splash" -> Items.SPLASH_POTION;
                case "lingering" -> Items.LINGERING_POTION;
                default -> Items.POTION;
            };
            return PotionContents.createItemStack(container, finalP);
        } catch (RuntimeException e) {
            return ItemStack.EMPTY;
        }
    }

    public static ProductName productName(@Nullable ServerLevel level, String product) {
        if (product == null || product.isEmpty()) return new ProductName("", "");
        ItemStack stack = ItemStack.EMPTY;
        if (product.startsWith("alch|")) {
            stack = alchemyDisplayStack(product);
        } else if (product.startsWith("fw|")) {
            stack = com.bmf.bmfstown.fireworks.FireworksCatalog.displayStack(product);
        } else {
            ResourceLocation rl = ResourceLocation.tryParse(plainProductItemId(product));
            if (rl != null) {
                Item item = BuiltInRegistries.ITEM.get(rl);
                if (item != Items.AIR) stack = new ItemStack(item);
            }
        }
        if (stack.isEmpty()) return new ProductName(product, "");
        String key = stack.getDescriptionId();
        String text = stack.getHoverName().getString();
        if (text == null || text.isBlank()) text = product;
        return new ProductName(text, key == null ? "" : key);
    }

    /** 订单产物在提示文本里的节点：普通物品保持物品链接，其余用可本地化的翻译键。 */
    public static NoticeNode productNode(@Nullable ServerLevel level, String product) {
        ProductName name = productName(level, product);
        if (name.key().isEmpty()) return NoticeNode.text(name.text());
        String plainId = plainProductItemId(product);
        ResourceLocation rl = ResourceLocation.tryParse(plainId);
        if (rl != null && BuiltInRegistries.ITEM.get(rl) != Items.AIR) {
            return NoticeNode.item(plainId, name.key(), name.text());
        }
        return NoticeNode.trans(name.key());
    }

    private static NoticeNode orderNode(ServerLevel level, Town town, TownProduction.Order order) {
        ProductName name = productName(level, order.product());
        return NoticeNode.link(NoticeNode.LinkType.ORDER, order.id(), town.id(), "",
                name.text(), name.key(), "notice.bmfstown.hover.order");
    }

    public static void orderReported(ServerLevel level, UUID townId, TownProduction.Order order,
                                     String state, @Nullable Component reason) {
        if (level == null || townId == null || order == null) return;
        Town town = TownSaveData.get(level).findTown(townId);
        if (town == null) return;
        String canonicalState = reason != null && !reason.getString().isBlank()
                ? canonical(reason) : "state:" + (state == null ? "" : state);
        String signature = (state == null ? "" : state) + "|" + canonicalState;
        // 同一订单同一阻塞状态持续上报是同一次失败；换原因或解除后再失败才是新事件。
        if (signature.equals(ORDER_BLOCK_STATE.put(order.id(), signature))) return;
        NoticeNode detail;
        NoticeNode text;
        if (reason != null && !reason.getString().isBlank()) {
            detail = linkified(reason);
            text = NoticeNode.trans("notice.bmfstown.order.blocked", orderNode(level, town, order), detail);
        } else {
            detail = NoticeNode.text(state == null ? "" : state);
            text = NoticeNode.trans("notice.bmfstown.order.blocked_generic", orderNode(level, town, order));
        }
        NoticeCenter.townEvent(level, town, NoticeCategory.PRODUCTION, text, detail);
    }

    /** 订单继续/阻塞解除时仅清掉当前失败状态，旧通知不改行。 */
    public static void orderCleared(@Nullable TownProduction.Order order) {
        if (order != null) ORDER_BLOCK_STATE.remove(order.id());
    }

    public static void orderCompleted(ServerLevel level, UUID townId, TownProduction.Order order) {
        if (level == null || townId == null || order == null) return;
        Town town = TownSaveData.get(level).findTown(townId);
        if (town == null) return;
        ORDER_BLOCK_STATE.remove(order.id());
        NoticeNode text = NoticeNode.trans("notice.bmfstown.order.done", orderNode(level, town, order));
        NoticeCenter.townEvent(level, town, NoticeCategory.PRODUCTION, text, null);
    }

    // ---------------- 来访 / 迁徙 ----------------

    public static void visitAnnounced(ServerLevel level, Town host, Resident guest, boolean arrived,
                                      @Nullable String factionName, boolean trade) {
        visitAnnounced(level, host, guest, arrived, null, factionName, trade);
    }

    /** factionId 非空时外镇名称成为可点击的外镇档案链接；来访/离开按事件所属城镇发给全体成员。 */
    public static void visitAnnounced(ServerLevel level, Town host, Resident guest, boolean arrived,
                                      @Nullable UUID factionId, @Nullable String factionName, boolean trade) {
        if (level == null || host == null || guest == null) return;
        NoticeCategory category = trade ? NoticeCategory.TRADE : NoticeCategory.MIGRATION;
        NoticeNode text;
        if (factionName == null) {
            text = NoticeNode.trans("town.bmfstown.foreign.wanderer." + (arrived ? "arrived" : "departed"),
                    townNode(host));
        } else {
            NoticeNode factionNode = factionId == null
                    ? NoticeNode.text(factionName)
                    : NoticeNode.foreign(factionId, host.id(), factionName);
            text = NoticeNode.trans(arrived ? "msg.bmfstown.foreign.arrived" : "msg.bmfstown.foreign.departed",
                    NoticeNode.trans("town.bmfstown.foreign.faction", factionNode), townNode(host));
        }
        // 记录隐藏的来访者引用（不加入显示文本），离开时用于原位失效旧记录。
        NoticeNode guestRef = NoticeNode.resident(guest.getUUID(), guest.getName().getString(), "");
        if (!arrived) NoticeCenter.staleTarget(level, guest.getUUID());
        NoticeCenter.townEvent(level, host, category, text, guestRef);
    }

    /** 敌对来访预警：按事件所属城镇发给全体成员，现场是否有人在不再影响记录。 */
    public static void visitWarning(ServerLevel level, Town host) {
        if (level == null || host == null) return;
        NoticeNode text = NoticeNode.trans("town.bmfstown.foreign.warning", townNode(host));
        NoticeCenter.townEvent(level, host, NoticeCategory.WAR, text, null);
    }

    public static void residencyRequested(ServerLevel level, Town host, Resident guest) {
        if (level == null || host == null || guest == null) return;
        NoticeNode text = NoticeNode.trans("message.bmfstown.visit.residency_request",
                residentNode(guest), townNode(host));
        NoticeCenter.townEvent(level, host, NoticeCategory.MIGRATION, text, null);
    }

    public static void townNews(ServerLevel level, Town host, Component message, NoticeCategory category,
                                @Nullable UUID scopeTown) {
        if (level == null || host == null) return;
        NoticeCenter.townEvent(level, host, category, NoticeNode.fromComponent(message), null, scopeTown);
    }

    public static void worldNews(ServerLevel level, NoticeCategory category, NoticeNode text) {
        if (level == null) return;
        NoticeCenter.worldEvent(level, NoticeCenter.allPlayers(level), category, text, null);
    }

    // ---------------- 知识 / 社交 ----------------

    public static void knowledgeUnlocked(ServerLevel level, Town town, Component message, UUID townId) {
        knowledgeUnlocked(level, town, NoticeNode.fromComponent(message), townId);
    }

    /** 知识事件：按事件所属城镇发给全体成员；带真实条目数据时附图鉴链接。 */
    public static void knowledgeUnlocked(ServerLevel level, Town town, NoticeNode text, UUID townId) {
        if (level == null || town == null) return;
        NoticeCenter.townEvent(level, town, NoticeCategory.KNOWLEDGE, text, null, townId);
    }

    public static void socialMilestone(ServerLevel level, Town town, Component message) {
        if (level == null || town == null) return;
        NoticeCenter.townEvent(level, town, NoticeCategory.SOCIAL, NoticeNode.fromComponent(message), null);
    }

    public static void tradeResult(ServerLevel level, UUID buyer, UUID townId, String key, Object... args) {
        if (level == null || buyer == null) return;
        NoticeCenter.eventTo(level, buyer, NoticeCategory.TRADE, NoticeNode.trans(key, args), null, townId);
    }

    public static void dimensionNews(ServerLevel level, NoticeCategory category, NoticeNode text) {
        if (level == null) return;
        NoticeCenter.event(level, new ArrayList<>(level.players()), category, text, null, null);
    }

    public static void bindingResult(ServerLevel level, UUID owner, UUID townId, boolean full) {
        if (level == null || owner == null) return;
        String key = full ? "gui.bmfstown.binding.result.full" : "gui.bmfstown.binding.delivered";
        NoticeCenter.eventTo(level, owner, NoticeCategory.PRODUCTION, NoticeNode.trans(key), null, townId);
    }

    /**
     * 石匠装饰委托异步收尾：迁入通知系统，撤销原聊天框播报。
     * 委托结果按发起人个人投递（可离线），范围仍归属委托所在城镇。
     */
    public static void decorationResult(ServerLevel level, @Nullable UUID requester, @Nullable UUID townId,
                                        boolean canceled, int completed, int total) {
        if (level == null || requester == null) return;
        String key = canceled ? "mason.bmfstown.decoration.canceled" : "mason.bmfstown.decoration.done";
        NoticeCenter.eventTo(level, requester, NoticeCategory.PRODUCTION,
                NoticeNode.trans(key, completed, total), null, townId);
    }

    // ---------------- 战争与安全 ----------------

    public static void warStateChanged(ServerLevel level, Town town, RaidHudPackets.View view) {
        if (level == null || town == null || view == null) return;
        String faction = view.faction() == null || view.faction().isBlank() ? "" : view.faction();
        NoticeNode townNode = NoticeNode.town(town.id(), town.name());
        NoticeNode text = switch (view.state()) {
            case WARNING -> NoticeNode.trans("notice.bmfstown.war.warning", townNode,
                    faction.isEmpty() ? NoticeNode.empty() : NoticeNode.text(faction));
            case DEMAND -> NoticeNode.trans("notice.bmfstown.war.demand", townNode);
            case BATTLE -> NoticeNode.trans("notice.bmfstown.war.battle", townNode);
            case WON -> NoticeNode.trans("notice.bmfstown.war.won", townNode);
            case FAILED -> NoticeNode.trans("notice.bmfstown.war.failed", townNode);
            case PAID -> NoticeNode.trans("notice.bmfstown.war.paid", townNode);
            case WITHDREW -> NoticeNode.trans("notice.bmfstown.war.withdrew", townNode);
            default -> null;
        };
        if (text == null) return;
        NoticeCenter.townEvent(level, town, NoticeCategory.WAR, text, null);
    }

    public static void residentHurt(ServerLevel level, Resident victim, Entity attacker) {
        if (level == null || victim == null || attacker == null) return;
        long now = level.getGameTime();
        Long last = HURT_AT.get(victim.getUUID());
        if (last != null && now >= last && now - last < 200) return;
        HURT_AT.put(victim.getUUID(), now);
        NoticeNode attackerNode = NoticeNode.text(attacker.getName().getString());
        NoticeNode text = NoticeNode.trans("notice.bmfstown.danger.hurt", residentNode(victim), attackerNode);
        UUID townId = victim.getIdentity().isForeignVisitor() ? null : victim.getIdentity().townId();
        Town town = townId == null ? null : TownSaveData.get(level).findTown(townId);
        if (town != null) {
            noticeDangerWithLocation(level, town, victim.blockPosition(), text);
        } else {
            List<ServerPlayer> nearby = NoticeCenter.nearby(level, victim.getX(), victim.getY(), victim.getZ(), 16.0D);
            NoticeCenter.event(level, nearby, NoticeCategory.DANGER, text, null, null);
        }
    }

    public static void residentDied(ServerLevel level, Resident dead) {
        if (level == null || dead == null) return;
        residentGone(level, dead);
        if (dead.getIdentity().isForeignVisitor() || dead.getIdentity().townId() == null) return;
        Town town = TownSaveData.get(level).findTown(dead.getIdentity().townId());
        if (town == null) return;
        NoticeNode text = NoticeNode.trans("notice.bmfstown.danger.died", residentNode(dead));
        noticeDangerWithLocation(level, town, dead.blockPosition(), text);
    }

    /**
     * 安危事件发生在具体位置：按城镇成员 UUID 分发，每名成员各记一条。
     * 具备定位条件（同维度）的管理者附带可直接定位的地点链接，其余成员收纯文字；
     * 权限差异只影响附加信息，不把任何成员排除在通知之外。
     */
    private static void noticeDangerWithLocation(ServerLevel level, Town town, net.minecraft.core.BlockPos pos,
                                                 NoticeNode baseText) {
        if (town.members().isEmpty()) return;
        String dim = level.dimension().location().toString();
        boolean locatable = town.dimension().equals(dim);
        List<UUID> managers = new ArrayList<>();
        List<UUID> others = new ArrayList<>();
        for (UUID member : town.members().keySet()) {
            if (locatable && town.canManage(level, member)) managers.add(member);
            else others.add(member);
        }
        if (!managers.isEmpty()) {
            NoticeNode loc = NoticeNode.locationLink(town.id(), dim, pos.getX(), pos.getY(), pos.getZ(),
                    "notice.bmfstown.link.location");
            NoticeNode text = NoticeNode.seq(baseText,
                    NoticeNode.trans("notice.bmfstown.danger.at", loc));
            NoticeCenter.townEventForMembers(level, town, managers, NoticeCategory.DANGER, text, null);
        }
        if (!others.isEmpty()) {
            NoticeCenter.townEventForMembers(level, town, others, NoticeCategory.DANGER, baseText, null);
        }
    }

    // ---------------- 历法 ----------------

    public static void calendarTick(MinecraftServer server) {
        if (server == null) return;
        ServerLevel overworld = server.overworld();
        if (overworld == null) return;
        TownCalendar.CalendarDate date = TownCalendar.get(overworld).today(overworld);
        int season = Math.floorMod((date.month() - 1) / 3, 4);
        long[] state = CALENDAR_STATE.get(server);
        if (state == null) {
            CALENDAR_STATE.put(server, new long[]{date.year(), date.month(), season});
            return;
        }
        if (state[0] == date.year() && state[1] == date.month() && state[2] == season) return;
        int oldSeason = (int) state[2];
        int oldMonth = (int) state[1];
        long oldYear = state[0];
        state[0] = date.year();
        state[1] = date.month();
        state[2] = season;
        if (oldYear == date.year() && oldMonth == date.month() && oldSeason == season) return;
        if (oldSeason != season) {
            NoticeNode text = NoticeNode.trans("notice.bmfstown.calendar.season",
                    NoticeNode.trans("diplomacy.bmfstown.season." + season));
            worldNews(overworld, NoticeCategory.CALENDAR, text);
        } else if (oldYear != date.year() || oldMonth != date.month()) {
            NoticeNode text = NoticeNode.trans("notice.bmfstown.calendar.month", date.year(), date.month());
            worldNews(overworld, NoticeCategory.CALENDAR, text);
        }
    }

    public static void resetForTests() {
        WORK_CURRENT.clear();
        ORDER_BLOCK_STATE.clear();
        HURT_AT.clear();
        RAID_STATES.clear();
    }

    public static Map<UUID, RaidHudPackets.State> raidStates(MinecraftServer server) {
        return RAID_STATES.computeIfAbsent(server, s -> new ConcurrentHashMap<>());
    }
}
