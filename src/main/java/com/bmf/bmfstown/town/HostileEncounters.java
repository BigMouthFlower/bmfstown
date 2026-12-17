package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.chronicle.Chronicle;
import com.bmf.bmfstown.config.Speeds;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.mixin.RavagerClockAccessor;
import com.bmf.bmfstown.network.TributePackets;
import com.bmf.bmfstown.town.HostileEncountersData.Actor;
import com.bmf.bmfstown.town.HostileEncountersData.Phase;
import com.bmf.bmfstown.town.HostileEncountersData.Role;
import com.bmf.bmfstown.town.HostileEncountersData.Terms;
import com.bmf.bmfstown.town.HostileEncountersData.Ticket;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.monster.Ravager;
import net.minecraft.world.entity.monster.Vex;
import net.minecraft.world.entity.projectile.EvokerFangs;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.ThrownPotion;
import net.minecraft.world.entity.raid.Raider;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.core.component.DataComponents;
import net.neoforged.neoforge.event.entity.EntityMobGriefingEvent;
import net.neoforged.neoforge.event.entity.living.MobEffectEvent;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.EntityTravelToDimensionEvent;
import net.minecraft.world.damagesource.DamageSource;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** One real envoy or battle per home town. Hostile actors only act while players can see a loaded battlefield. */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class HostileEncounters {
    private static final String TOWN = "BmfHostileTown", TOKEN = "BmfHostileTicket";
    private static final long DAY = 24_000L, NORMAL_WARNING = 3 * DAY, MURDER_WARNING = DAY;
    private static final int REST_DAYS = 12;
    private static final int ENGAGEMENT_RANGE = 80;
    private HostileEncounters() {}

    public static boolean inBattle(ServerLevel level, Town town) {
        if (town == null) return false;
        var ticket = HostileEncountersData.get(level).tickets.get(town.id());
        return ticket != null && ticket.phase == Phase.BATTLE && ForeignWorld.hostilityEnabled()
                && engaged(level, town, ticket);
    }

    public static boolean isRaider(LivingEntity living) {
        if (!(living.level() instanceof ServerLevel level)) return false;
        var t = ticket(level, living);
        var actor = t == null ? null : t.actors.get(living.getUUID());
        return actor != null && actor.role() != Role.ENVOY && t.phase == Phase.BATTLE;
    }

    /** Tag check only; no background search. Default enemy targeting must not attack another town's envoy or raider. */
    public static boolean managedActor(LivingEntity actor) {
        return actor.getPersistentData().hasUUID(TOKEN);
    }

    public static boolean targetsTown(LivingEntity actor, UUID townId) {
        if (townId == null || !(actor.level() instanceof ServerLevel level) || !isRaider(actor)) return false;
        var t = ticket(level, actor);
        var town = TownSaveData.get(level).findTown(townId);
        return town != null && t.route.town().equals(townId) && ForeignWorld.hostilityEnabled()
                && engaged(level, town, t);
    }

    private static boolean site(ServerLevel level, Town town) {
        return level.dimension().location().toString().equals(town.dimension());
    }

    private static Ticket ticket(ServerLevel level, Entity entity) {
        var tag = entity.getPersistentData();
        if (!tag.hasUUID(TOWN) || !tag.hasUUID(TOKEN)) return null;
        var t = HostileEncountersData.get(level).tickets.get(tag.getUUID(TOWN));
        return t != null && t.id.equals(tag.getUUID(TOKEN)) ? t : null;
    }

    private static void mark(Entity entity, Ticket ticket) {
        var tag = entity.getPersistentData();
        tag.putUUID(TOWN, ticket.route.town());
        tag.putUUID(TOKEN, ticket.id);
    }

    private static boolean real(ServerPlayer player) {
        return player.isAlive() && !player.isSpectator() && !player.isFakePlayer();
    }

    private static boolean inReach(ServerLevel level, Town town, BlockPos pos) {
        return level.players().stream().anyMatch(p -> real(p) && town.containsEntity(p.blockPosition())
                && p.distanceToSqr(Vec3.atCenterOf(pos)) <= ENGAGEMENT_RANGE * ENGAGEMENT_RANGE);
    }

    static boolean engaged(ServerLevel level, Town town, Ticket t) {
        if (!site(level, town) || !level.hasChunkAt(t.rally) || !inReach(level, town, t.rally)) return false;
        for (var row : t.actors.entrySet()) {
            var e = level.getEntity(row.getKey());
            if (e == null || !level.isPositionEntityTicking(e.blockPosition())) return false;
        }
        return true;
    }

    private static boolean canTalk(ServerLevel level, Town town, Ticket t, ServerPlayer player) {
        if (!ForeignWorld.hostilityEnabled() || !site(level, town) || t.phase != Phase.DEMAND
                || termsRemaining(level, t) <= 0 || !member(town, player)
                || !player.isAlive() || player.isSpectator() || !town.containsEntity(player.blockPosition())) return false;
        var entry = t.actors.entrySet().stream().filter(e -> e.getValue().role() == Role.ENVOY).findFirst().orElse(null);
        var envoy = entry == null ? null : level.getEntity(entry.getKey());
        return envoy instanceof LivingEntity live && live.isAlive() && ticket(level, envoy) == t
                && player.distanceToSqr(envoy) <= 36.0 && player.hasLineOfSight(envoy);
    }

    private static Ticket openFor(ServerPlayer player, UUID id) {
        var level = player.serverLevel();
        if (!level.getServer().isSameThread() || !ForeignWorld.hostilityEnabled()) return null;
        var data = HostileEncountersData.get(level);
        var town = TownSaveData.get(level).townAt(level, player.blockPosition());
        var t = town == null ? null : data.tickets.get(town.id());
        return t != null && !t.checkingOut && t.id.equals(id) && canTalk(level, town, t, player)
                && !ForeignWorld.extinct(ForeignVisitsData.get(level), t.route.faction()) ? t : null;
    }

    public static int pay(ServerPlayer player, UUID id) {
        var t = openFor(player, id);
        if (t == null) return 1;
        var level = player.serverLevel();
        var data = HostileEncountersData.get(level);
        var town = TownSaveData.get(level).findTown(t.route.town());
        t.checkingOut = true;
        try {
            int result = collect(level, town, player, validatedGoods(t), true);
            if (result != 0) return result;
            int streak = Math.min(4, data.terms.getOrDefault(t.route, new Terms(0, 0)).consecutive() + 1);
            close(level, data, t, streak);
            note(level, town, "paid");
            return 0;
        } finally {
            t.checkingOut = false;
        }
    }

    public static int refuse(ServerPlayer player, UUID id) {
        var t = openFor(player, id);
        if (t == null) return 1;
        var level = player.serverLevel();
        warning(level, HostileEncountersData.get(level), t, false);
        return 0;
    }

    static int collect(ServerLevel level, Town town, ServerPlayer payer, Map<Item, Integer> goods, boolean debit) {
        return TributeInventory.collect(level, town, payer, goods, debit);
    }

    private static Map<Item, Integer> validatedGoods(Ticket t) {
        var out = new LinkedHashMap<Item, Integer>();
        t.goods.forEach((name, count) -> {
            var key = ResourceLocation.tryParse(name);
            if (key != null && count > 0 && BuiltInRegistries.ITEM.containsKey(key)) {
                Item item = BuiltInRegistries.ITEM.get(key);
                if (item != Items.AIR) out.put(item, count);
            }
        });
        return out.size() == t.goods.size() ? out : Map.of();
    }

    private static void show(ServerPlayer player, Ticket t, Town town) {
        var goods = validatedGoods(t);
        var scan = TributeInventory.available(player.serverLevel(), town, player, goods);
        var lines = goods.entrySet().stream().map(e -> new TributePackets.Line(new ItemStack(e.getKey()),
                e.getValue(), scan.available().getOrDefault(e.getKey(), 0))).toList();
        TributePackets.show(player, t.id, lines, termsRemaining(player.serverLevel(), t));
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void envoyInteraction(PlayerInteractEvent.EntityInteract event) {
        if (hostileInteraction(event, event.getTarget())) {
            event.setCancellationResult(InteractionResult.CONSUME);
            event.setCanceled(true);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void envoySpecificInteraction(PlayerInteractEvent.EntityInteractSpecific event) {
        if (hostileInteraction(event, event.getTarget())) {
            event.setCancellationResult(InteractionResult.CONSUME);
            event.setCanceled(true);
        }
    }

    private static boolean hostileInteraction(PlayerInteractEvent event, Entity target) {
        if (!(event.getEntity() instanceof ServerPlayer player)
                || !(target instanceof LivingEntity actorEntity) || !managedActor(actorEntity)) return false;
        var level = player.serverLevel();
        var t = ticket(level, target);
        var actor = t == null ? null : t.actors.get(target.getUUID());
        if (actor != null && actor.role() == Role.ENVOY && event.getHand() == InteractionHand.MAIN_HAND) {
            var town = TownSaveData.get(level).findTown(t.route.town());
            long now = level.getGameTime();
            if (now - t.lastShown.getOrDefault(player.getUUID(), now - 4) >= 4) {
                if (t.lastShown.size() >= 64) t.lastShown.clear();
                t.lastShown.put(player.getUUID(), now);
                if (!ForeignWorld.hostilityEnabled()) player.displayClientMessage(
                        Component.translatable("gui.bmfstown.tribute.hostility_disabled"), true);
                else if (town != null && canTalk(level, town, t, player)) show(player, t, town);
                else player.displayClientMessage(Component.translatable("gui.bmfstown.tribute.invalid"), true);
            }
        }
        return true;
    }

    @SubscribeEvent
    public static void tick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        var data = HostileEncountersData.get(level);
        if (level.getGameTime() % 40 == 0) discoverTowns(level, data);
        for (var t : List.copyOf(data.tickets.values())) {
            var town = TownSaveData.get(level).findTown(t.route.town());
            if (town == null && level == level.getServer().overworld()) {
                close(level, data, t, -1);
            } else if (town != null && site(level, town)) {
                update(level, data, town, t);
            }
        }
    }

    private static void discoverTowns(ServerLevel level, HostileEncountersData data) {
        long day = today(level);
        var world = ForeignVisitsData.get(level);
        for (Town town : TownSaveData.get(level).allTowns()) {
            if (!site(level, town)) continue;
            if (data.firstGameDay.putIfAbsent(town.id(), day) == null) data.setDirty();
            if (!ForeignWorld.hostilityEnabled() || data.tickets.containsKey(town.id())
                    || day - data.firstGameDay.get(town.id()) < 5 || level.getGameTime() % 200 != 0
                    || presenting(level, town).isEmpty()) continue;
            for (UUID faction : world.factions.keySet()) {
                var rate = data.terms.get(new HostileEncountersData.Route(town.id(), faction));
                if ((rate == null || day >= rate.dueDay()) && ForeignWorld.raidEligible(level, town, faction)
                        && open(level, town, faction)) break;
            }
        }
    }

    private static long calendarTime(ServerLevel level) {
        return level.getServer().overworld().getDayTime();
    }

    static long termsRemaining(ServerLevel level, Ticket ticket) {
        return ticket.deadline == Long.MIN_VALUE ? Math.max(0, ticket.remaining)
                : Math.max(0, ticket.deadline - calendarTime(level));
    }

    private static long today(ServerLevel level) {
        return TownCalendar.absoluteDay(level.getServer().overworld());
    }

    private static BlockPos center(Town town) { return new BlockPos((int)(((long)town.min().getX() + town.max().getX()) / 2),
            town.min().getY(), (int)(((long)town.min().getZ() + town.max().getZ()) / 2)); }

    private static boolean member(Town town, ServerPlayer player) {
        return player.getUUID().equals(town.ownerId()) || town.isMember(player.getUUID());
    }

    private static List<ServerPlayer> presenting(ServerLevel level, Town town) {
        return level.players().stream().filter(p -> real(p) && town.containsEntity(p.blockPosition())
                && member(town, p)).toList();
    }

    static boolean open(ServerLevel level, Town town, UUID faction) {
        var data = HostileEncountersData.get(level);
        if (!site(level, town) || data.tickets.containsKey(town.id()) || presenting(level, town).isEmpty()
                || !ForeignWorld.raidEligible(level, town, faction)) return false;
        var spot = envoySpot(level, town);
        if (spot == null) return false;
        var shipment = ForeignWorld.startExpedition(level, faction, true);
        if (shipment == null && ForeignWorld.availableNativePopulation(level, faction) > 0)
            shipment = ForeignWorld.startExpedition(level, faction, false);
        if (shipment == null) return false;
        var envoy = ForeignVisits.newResident(level, spot, shipment.archive());
        if (envoy == null) {
            ForeignWorld.finishExpedition(level, shipment, null, false);
            return false;
        }
        var t = new Ticket(UUID.randomUUID(), town.id(), faction, spot);
        t.expedition = shipment;
        t.deadline = calendarTime(level) + NORMAL_WARNING;
        var rate = data.terms.getOrDefault(t.route, new Terms(0, 0));
        estimate(level, town, today(level) - data.firstGameDay.getOrDefault(town.id(), today(level)), rate.consecutive())
                .forEach((item, count) -> t.goods.put(BuiltInRegistries.ITEM.getKey(item).toString(), count));
        prepareActor(envoy, t, Role.ENVOY);
        envoy.setNoAi(true);
        data.tickets.put(town.id(), t);
        if (!level.addFreshEntity(envoy) || shipment.person() != null && !ForeignWorld.bindExpedition(level, shipment, envoy.getUUID())) {
            close(level, data, t, -1);
            return false;
        }
        data.setDirty();
        note(level, town, "envoy");
        for (ServerPlayer player : presenting(level, town)) t.nearbyPlayers.add(player.getUUID());
        return true;
    }

    private static Map<Item, Integer> estimate(ServerLevel level, Town town, long age, int streak) {
        var census = TownResidentDirectory.get(level).population(town.id());
        int population = census.residents();
        int base = 6 + Math.min(15, population) + Math.min(20, census.professions() * 2)
                + (int)Math.clamp(age / 6, 0, 15);
        int rate = 4 + Math.clamp(streak, 0, 4);
        var goods = new LinkedHashMap<Item, Integer>();
        goods.put(Items.BREAD, (base * rate + 3) / 4);
        goods.put(Items.IRON_INGOT, ((base / 4 + 1) * rate + 3) / 4);
        if (population >= 10 || age >= 18) goods.put(Items.COPPER_INGOT, ((base / 2 + 1) * rate + 3) / 4);
        return goods;
    }

    private static void prepareActor(Mob actor, Ticket ticket, Role role) {
        actor.setPersistenceRequired();
        if (actor instanceof Resident resident) {
            resident.getIdentity().setTownId(null);
            if (role != Role.ENVOY) resident.setNoAi(false);
        }
        mark(actor, ticket);
        ticket.actors.put(actor.getUUID(), new Actor(role, actor.blockPosition().immutable()));
    }

    private static void warning(ServerLevel level, HostileEncountersData data, Ticket t, boolean killed) {
        if (t.phase != Phase.DEMAND) return;
        switchToWarning(level, data, t, killed, calendarTime(level));
    }

    private static void switchToWarning(ServerLevel level, HostileEncountersData data, Ticket t,
                                        boolean killed, long beginsAt) {
        t.phase = Phase.WARNING;
        t.deadline = beginsAt + (killed ? MURDER_WARNING : NORMAL_WARNING);
        t.lastWarningSample = termsRemaining(level, t);
        t.remaining = 0;
        for (UUID id : List.copyOf(t.actors.keySet())) removeActor(level, t, id, killed);
        data.setDirty();
        var town = TownSaveData.get(level).findTown(t.route.town());
        if (town != null) note(level, town, killed ? "warning_short" : "warning");
    }

    private static void update(ServerLevel level, HostileEncountersData data, Town town, Ticket t) {
        if (!ForeignWorld.hostilityEnabled()) { t.nearbyPlayers.clear(); return; }
        if (t.phase == Phase.DEMAND || t.phase == Phase.WARNING) {
            if (ForeignWorld.extinct(ForeignVisitsData.get(level), t.route.faction())) {
                close(level, data, t, -1);
                return;
            }
            // 期限遵守实际游戏日历（睡过一夜也会推进）。离开不产生伤亡、
            // 不生成第二队；只有期限到了且回到已加载战场，才可能真正开打。
            if (t.deadline == Long.MIN_VALUE) {
                t.deadline = calendarTime(level) + Math.max(0, t.remaining);
                data.setDirty();
            }
            if (t.phase == Phase.DEMAND && termsRemaining(level, t) == 0) {
                switchToWarning(level, data, t, false, t.deadline);
            }
            notifyReturning(level, town, t);
            if (t.phase == Phase.WARNING && termsRemaining(level, t) == 0
                    && level.getGameTime() % 40 == 0 && engaged(level, town, t)) launch(level, data, town, t);
            return;
        }
        notifyReturning(level, town, t);
        if (!engaged(level, town, t)) return;
        if (t.remaining > 0) { t.remaining--; data.setDirty(); }
        // 先判定重创与到时，不能在结算刻再派一次近战指令。
        if (t.phase == Phase.BATTLE) {
            if (t.initial > 0 && (t.casualties >= t.initial || t.initial >= 3 && t.casualties * 2 >= t.initial)) {
                victory(level, data, town, t);
            } else if (t.actors.isEmpty()) {
                close(level, data, t, 0); // 行政移除或切和平不是实际阵亡，也不冒充守胜。
            } else if (t.remaining == 0 || level.getDifficulty() == net.minecraft.world.Difficulty.PEACEFUL) {
                withdraw(level, data, t);
                note(level, town, "time_up");
            } else if (level.getGameTime() % 20 == 0) orderRaiders(level, town, t);
        } else if (t.phase == Phase.WITHDRAW) {
            if (level.getGameTime() % 20 == 0) orderWithdrawal(level, data, town, t);
            if (t.remaining == 0 || t.actors.isEmpty()) close(level, data, t, 0);
        }
    }

    private static void launch(ServerLevel level, HostileEncountersData data, Town town, Ticket t) {
        if (level.getDifficulty() == net.minecraft.world.Difficulty.PEACEFUL) return;
        int natives = ForeignWorld.availableNativePopulation(level, t.route.faction());
        int size = natives < 12 ? 3 : natives < 35 ? 6 : 9;
        var points = battlePositions(level, town, size, t.id, t.rally.getY());
        if (points.size() < size) return;
        var shipment = ForeignWorld.startExpedition(level, t.route.faction(), true);
        if (shipment == null) shipment = ForeignWorld.startExpedition(level, t.route.faction(), false);
        if (shipment == null) return;
        t.expedition = shipment;
        t.phase = Phase.BATTLE;
        t.deadline = Long.MIN_VALUE;
        int nativeLimit = Math.min(natives, Math.min(3, size / 2));
        for (int i = 0; i < points.size(); i++) {
            var pos = points.get(i);
            Role role = i == 0 && shipment.person() != null ? Role.LEADER
                    : i > 0 && i <= nativeLimit ? Role.NATIVE : Role.MERCENARY;
            Mob actor;
            if (role == Role.LEADER || role == Role.NATIVE) {
                actor = ForeignVisits.newResident(level, pos, role == Role.LEADER ? shipment.archive() : null);
                if (actor != null && role == Role.NATIVE) actor.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.STONE_SWORD));
            } else {
                actor = recruit(level, pos, size, i);
            }
            if (actor == null) continue;
            prepareActor(actor, t, role);
            if (!level.addFreshEntity(actor)) t.actors.remove(actor.getUUID());
            else if (role == Role.LEADER && !ForeignWorld.bindExpedition(level, shipment, actor.getUUID())) {
                t.actors.remove(actor.getUUID());
                actor.discard();
            }
        }
        t.initial = t.actors.size();
        if (t.initial == 0) {
            close(level, data, t, 0);
            return;
        }
        t.remaining = t.initial <= 3 ? 7200 : t.initial <= 6 ? 9600 : 12000;
        data.setDirty();
        note(level, town, "raid");
    }

    // 按从队尾倒数的席位编组：首席留给重要人物，原生人手不足时只补普通兵。
    static Raider recruit(ServerLevel level, BlockPos pos, int size, int slot) {
        EntityType<? extends Raider> type = switch (size - slot) {
            case 1 -> size == 6 ? EntityType.WITCH : EntityType.PILLAGER;
            case 2 -> EntityType.VINDICATOR;
            case 3 -> size == 9 ? EntityType.WITCH : EntityType.PILLAGER;
            case 4 -> size == 9 ? EntityType.EVOKER : EntityType.VINDICATOR;
            case 5 -> size == 9 ? EntityType.RAVAGER : EntityType.PILLAGER;
            default -> EntityType.PILLAGER;
        };
        if (type == EntityType.RAVAGER && !ravagerFits(level, pos)) type = EntityType.PILLAGER;
        var actor = type.create(level);
        if (actor == null) return null;
        actor.moveTo(pos.getBottomCenter());
        actor.finalizeSpawn(level, level.getCurrentDifficultyAt(pos), MobSpawnType.EVENT, null);
        return actor;
    }

    // 宽体必须有真实空间；边缘允许一级矮坡，不能悬在沟谷或贴进墙内。
    private static boolean ravagerFits(ServerLevel level, BlockPos pos) {
        var box = EntityType.RAVAGER.getSpawnAABB(pos.getX() + .5, pos.getY(), pos.getZ() + .5);
        if (!level.hasChunksAt(pos.offset(-1, 0, -1), pos.offset(1, 0, 1))
                || !level.getWorldBorder().isWithinBounds(box) || !level.noCollision(box)
                || !level.getEntitiesOfClass(LivingEntity.class, box).isEmpty()) return false;
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
            var under = pos.offset(x, -1, z);
            if (!level.getBlockState(under).isFaceSturdy(level, under, net.minecraft.core.Direction.UP)
                    && !level.getBlockState(under.below()).isFaceSturdy(level, under.below(), net.minecraft.core.Direction.UP))
                return false;
        }
        return true;
    }

    private static BlockPos envoySpot(ServerLevel level, Town town) {
        var plazas = town.zones(TownWandMode.PLAZA);
        var seeds = new ArrayList<BlockPos>();
        for (var plaza : plazas) seeds.add(plaza.min());
        seeds.add(center(town));
        // 没有广场或选区底部离地面太远时，在场成员附近也能安全递交索求。
        for (var player : presenting(level, town)) seeds.add(player.blockPosition());
        for (var seed : seeds) {
            if (!level.isPositionEntityTicking(seed) || !inReach(level, town, seed)) continue;
            for (int dy = 0; dy <= 16; dy++) for (int dx = -1; dx <= 2; dx++) for (int dz = -1; dz <= 2; dz++) {
                var p = seed.offset(dx, dy, dz);
                if (!town.containsEntity(p) || !safe(level, p) || !inReach(level, town, p)) continue;
                var box = EntityType.PLAYER.getSpawnAABB(p.getX() + .5, p.getY(), p.getZ() + .5);
                if (level.noCollision(box) && level.getEntitiesOfClass(LivingEntity.class, box).isEmpty()) return p;
            }
        }
        return null;
    }

    private static List<BlockPos> battlePositions(ServerLevel level, Town town, int wanted, UUID seed, int ground) {
        var result = new ArrayList<BlockPos>(wanted);
        // 镇界是按 XZ 认定的；选区底面可能深在地底，海拔参考使者实际落脚点。
        var c = center(town).atY(ground);
        int side = Math.floorMod(seed.hashCode(), 4);
        for (int radius : new int[]{4, 8, 12}) for (int step = 0; step < 4; step++) {
            int direction = (side + step) & 3;
            for (int shift = -12; shift <= 12; shift += 3) {
                int x = direction == 0 ? town.min().getX() - radius : direction == 1 ? town.max().getX() + radius : c.getX() + shift;
                int z = direction == 2 ? town.min().getZ() - radius : direction == 3 ? town.max().getZ() + radius : c.getZ() + shift;
                var column = new BlockPos(x, c.getY(), z);
                if (!level.isPositionEntityTicking(column) || !inReach(level, town, column)) continue;
                var p = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column);
                if (town.containsEntity(p) || Math.abs(p.getY() - c.getY()) > 20 || !safe(level, p)
                        || TownSaveData.get(level).townAt(level, p) != null || result.contains(p)) continue;
                if (result.size() < wanted) {
                    result.add(p.immutable());
                    if (result.size() < wanted) continue;
                    if (wanted != 9 || ravagerFits(level, result.get(4))) return result;
                    // 优先交换现有九个站位。全都过窄才继续扫外缘，最多仍为 3×4×9 个候选点。
                    for (int i = 0; i < wanted; i++) if (ravagerFits(level, result.get(i))) {
                        java.util.Collections.swap(result, i, 4);
                        return result;
                    }
                } else if (result.stream().noneMatch(q -> q.distSqr(p) < 9) && ravagerFits(level, p)) {
                    result.set(4, p.immutable());
                    return result;
                }
            }
        }
        return result;
    }

    private static boolean safe(ServerLevel level, BlockPos p) {
        return level.hasChunkAt(p) && level.getWorldBorder().isWithinBounds(p)
                && level.getBlockState(p.below()).isFaceSturdy(level, p.below(), net.minecraft.core.Direction.UP)
                && level.getBlockState(p).getCollisionShape(level, p).isEmpty()
                && level.getBlockState(p.above()).getCollisionShape(level, p.above()).isEmpty()
                && level.getFluidState(p).isEmpty() && level.getFluidState(p.above()).isEmpty();
    }

    private static void orderRaiders(ServerLevel level, Town town, Ticket t) {
        for (var e : t.actors.entrySet()) {
            if (!(level.getEntity(e.getKey()) instanceof Mob actor) || !actor.isAlive()) continue;
            t.actors.put(e.getKey(), new Actor(e.getValue().role(), actor.blockPosition().immutable()));
            var target = nearestTarget(level, town, actor, t);
            if (e.getValue().role() == Role.LEADER) {
                // 不沿着上一轮的集结路径继续冲进近战；没有目标时不独自进城。
                actor.setTarget(null);
                actor.getNavigation().stop();
                if (target == null) continue;
                actor.getLookControl().setLookAt(target);
                if (actor.distanceToSqr(target) < 36) {
                    var away = actor.position().subtract(target.position()).normalize().scale(6).add(actor.position());
                    var pos = BlockPos.containing(away);
                    if (level.isPositionEntityTicking(pos)) actor.getNavigation().moveTo(pos.getX() + .5, pos.getY(), pos.getZ() + .5, Speeds.hurry());
                }
                continue;
            }
            if (target == null) {
                actor.setTarget(null);
                actor.getNavigation().moveTo(t.rally.getX() + .5, t.rally.getY(), t.rally.getZ() + .5, Speeds.hurry());
                continue;
            }
            actor.setTarget(target);
            if (actor.getType() == EntityType.EVOKER && (!actor.hasLineOfSight(target) || actor.distanceToSqr(target) > 144)) {
                // 原版唤魔者没有追击 Goal，且尖牙可能穿墙；先寻路取得视野。
                actor.setTarget(null);
                actor.getNavigation().moveTo(target, Speeds.hurry());
            } else if (actor instanceof Resident) {
                actor.getLookControl().setLookAt(target);
                if (actor.distanceToSqr(target) <= 6.25 && actor.hasLineOfSight(target)) actor.doHurtTarget(target);
                else actor.getNavigation().moveTo(target, Speeds.hurry());
            }
        }
    }

    private static LivingEntity nearestTarget(ServerLevel level, Town town, Mob actor, Ticket t) {
        LivingEntity nearest = null;
        double dist = ENGAGEMENT_RANGE * ENGAGEMENT_RANGE;
        for (ServerPlayer p : level.players()) if (real(p) && !p.isCreative() && town.containsEntity(p.blockPosition())
                && actor.distanceToSqr(p) < dist) { nearest = p; dist = actor.distanceToSqr(p); }
        for (Resident r : level.getEntitiesOfClass(Resident.class, actor.getBoundingBox().inflate(24), r ->
                r.isAlive() && !t.actors.containsKey(r.getUUID()) && town.id().equals(r.getIdentity().townId()))) {
            if (actor.distanceToSqr(r) < dist) { nearest = r; dist = actor.distanceToSqr(r); }
        }
        return nearest;
    }

    @Occurrence(value = "town.hostile.defended", topic = "town.foreign")
    private static void victory(ServerLevel level, HostileEncountersData data, Town town, Ticket t) {
        if (t.phase != Phase.BATTLE) return;
        t.won = true;
        withdraw(level, data, t);
        Chronicle.add(level, town.id(), "hostile:defended:" + t.id, "奇闻",
                "「" + town.name() + "」击退了外镇来袭。", null, null);
        note(level, town, "defended");
    }

    private static void withdraw(ServerLevel level, HostileEncountersData data, Ticket t) {
        t.phase = Phase.WITHDRAW;
        t.remaining = 400;
        for (UUID id : t.actors.keySet()) if (level.getEntity(id) instanceof Mob mob) standDown(mob);
        data.setDirty();
    }

    // 仅限由外镇战局接管移动的领队与撤退队员。保留浮水，不保留独立攻击和日常漫步。
    private static void standDown(Mob mob) {
        if (mob instanceof Ravager beast && charging(beast)) {
            // 原版 roar() 在 hurt 被拒后仍直接 push。仅撤离解除蓄势，暂停不改服务端计时。
            var clocks = (RavagerClockAccessor) beast;
            clocks.bmfstown$setStun(0);
            clocks.bmfstown$setRoar(0);
            syncCharge(beast, false);
        }
        mob.setTarget(null);
        mob.getNavigation().stop();
        mob.targetSelector.removeAllGoals(g -> true);
        for (var running : List.copyOf(mob.goalSelector.getAvailableGoals())) {
            if (!(running.getGoal() instanceof FloatGoal)) mob.goalSelector.removeGoal(running.getGoal());
        }
    }

    private static void orderWithdrawal(ServerLevel level, HostileEncountersData data, Town town, Ticket t) {
        for (UUID id : List.copyOf(t.actors.keySet())) if (level.getEntity(id) instanceof Mob actor) {
            if (!town.containsEntity(actor.blockPosition())
                    && actor.distanceToSqr(Vec3.atCenterOf(t.rally)) > 24 * 24) {
                removeActor(level, t, id, false);
                data.setDirty();
            } else {
                var direction = actor.position().subtract(Vec3.atCenterOf(t.rally)).normalize();
                var away = actor.position().add(direction.scale(9));
                var pos = BlockPos.containing(away);
                if (level.hasChunkAt(pos)) actor.getNavigation().moveTo(away.x, away.y, away.z, Speeds.hurry());
                actor.setTarget(null);
            }
        }
    }

    private static void close(ServerLevel level, HostileEncountersData data, Ticket t, int streak) {
        for (UUID id : List.copyOf(t.actors.keySet())) removeActor(level, t, id, false);
        finishExpedition(level, t, null, false);
        data.tickets.remove(t.route.town(), t);
        if (streak >= 0) data.terms.put(t.route, new Terms(streak, today(level) + REST_DAYS));
        data.setDirty();
    }

    private static void finishExpedition(ServerLevel level, Ticket t, CompoundTag archive, boolean died) {
        if (t.expedition == null) return;
        ForeignWorld.finishExpedition(level, t.expedition, archive, died && t.expedition.person() != null);
        t.expedition = null;
    }

    private static void removeActor(ServerLevel level, Ticket t, UUID id, boolean died) {
        var actor = t.actors.remove(id);
        if (actor == null) return;
        if (died && actor.role() != Role.ENVOY && t.phase == Phase.BATTLE) t.casualties++;
        var e = level.getEntity(id);
        if (actor.role() == Role.ENVOY || actor.role() == Role.LEADER) {
            if (died && actor.role() == Role.ENVOY
                    && (t.expedition == null || t.expedition.person() == null)) {
                ForeignWorld.nativeCasualty(level, t.route.faction(), id);
            }
            finishExpedition(level, t, !died && e instanceof Resident r ? archive(r) : null, died);
            if (actor.role() == Role.LEADER && !t.actors.isEmpty()) {
                // 领队先死或先退也不能提前释放全队名额；剩余队员继续占用无重要人物的租约。
                t.expedition = ForeignWorld.startExpedition(level, t.route.faction(), false);
            }
        } else if (actor.role() == Role.NATIVE && died) ForeignWorld.nativeCasualty(level, t.route.faction(), id);
        if (e != null && !died) e.discard();
    }

    private static CompoundTag archive(Resident resident) {
        var tag = ForeignVisits.archive(resident);
        var stored = tag.getCompound("NeoForgeData");
        stored.remove(TOWN);
        stored.remove(TOKEN);
        tag.remove("NoAI");
        tag.remove("PersistenceRequired");
        return tag;
    }

    /** Called after the canonical engine death receipt, not at the cancelable death event. */
    public static void onDeathAccepted(LivingEntity entity, DamageSource damage) {
        if (!(entity.level() instanceof ServerLevel level) || !managedActor(entity)) return;
        var t = ticket(level, entity);
        var actor = t == null ? null : t.actors.get(entity.getUUID());
        if (actor == null) return;
        var data = HostileEncountersData.get(level);
        if (actor.role() == Role.ENVOY && t.phase == Phase.DEMAND) {
            var source = damage.getEntity();
            if (source instanceof ServerPlayer p && !p.isFakePlayer()) warning(level, data, t, true);
            else {
                removeActor(level, t, entity.getUUID(), true);
                warning(level, data, t, false);
            }
        } else {
            removeActor(level, t, entity.getUUID(), true);
            data.setDirty();
        }
    }

    @SubscribeEvent
    public static void dimensionTravel(EntityTravelToDimensionEvent event) {
        if (event.getEntity() instanceof LivingEntity actor && managedActor(actor)) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void actorLeaves(EntityLeaveLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !(event.getEntity() instanceof Mob actor)
                || actor.getRemovalReason() != Entity.RemovalReason.DISCARDED || !managedActor(actor)) return;
        var t = ticket(level, actor);
        if (t == null || !t.actors.containsKey(actor.getUUID())) return;
        var data = HostileEncountersData.get(level);
        removeActor(level, t, actor.getUUID(), false);
        if (t.phase == Phase.DEMAND) warning(level, data, t, false);
        data.setDirty();
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void battleDamage(LivingIncomingDamageEvent event) {
        if (!(event.getEntity().level() instanceof ServerLevel level)) return;
        Entity source = event.getSource().getEntity();
        Entity direct = event.getSource().getDirectEntity();
        Ticket outgoing = source == null ? null : ticket(level, source);
        if (outgoing == null && direct != null) outgoing = ticket(level, direct);
        if (outgoing != null) {
            var town = TownSaveData.get(level).findTown(outgoing.route.town());
            if (!ForeignWorld.hostilityEnabled() || outgoing.phase != Phase.BATTLE || town == null
                    || !engaged(level, town, outgoing) || !validVictim(event.getEntity(), town)
                    || direct instanceof EvokerFangs fangs && (fangs.getOwner() == null
                    || !fangs.getOwner().hasLineOfSight(event.getEntity()))) {
                event.setCanceled(true);
                return;
            }
        } else if (direct != null && direct.getPersistentData().hasUUID(TOKEN)) {
            event.setCanceled(true);
            return;
        }
        var incoming = ticket(level, event.getEntity());
        if (incoming != null) { // 使者留在加载区也不能在本镇最后一位玩家离场后被杀。
            var town = TownSaveData.get(level).findTown(incoming.route.town());
            if (!ForeignWorld.hostilityEnabled() || town == null || !engaged(level, town, incoming)) event.setCanceled(true);
        }
    }

    private static boolean validVictim(LivingEntity victim, Town town) {
        return victim instanceof Resident r && town.id().equals(r.getIdentity().townId())
                || victim instanceof ServerPlayer p && real(p) && town.containsEntity(p.blockPosition());
    }

    @SubscribeEvent
    public static void projectileJoin(EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        Entity entity = event.getEntity();
        if (entity instanceof Mob actor && managedActor(actor)) {
            // 原版重载时重建 Goal；同一支军队不得又被原版村庄袭击征召或跨镇自行选敌。
            if (actor instanceof Raider raider) {
                raider.setCanJoinRaid(false);
                raider.targetSelector.removeAllGoals(g -> true);
            }
            var t = ticket(level, actor);
            // 领队由战局统一控距，不让普通镇民的散步和还击 Goal 抢回导航。
            var state = t == null ? null : t.actors.get(actor.getUUID());
            if (state != null && (t.phase == Phase.WITHDRAW || state.role() == Role.LEADER)) standDown(actor);
            // 追踪事件可能早于其余队员加载，等战场首次可推进时统一补发剩余计时。
            else if (state != null && t.phase == Phase.BATTLE && event.loadedFromDisk()
                    && actor instanceof Ravager beast && charging(beast)) t.mutedRavagers.add(actor.getUUID());
            return;
        }
        Entity owner = entity instanceof Projectile shot ? shot.getOwner()
                : entity instanceof EvokerFangs fangs ? fangs.getOwner()
                : entity instanceof Vex vex ? vex.getOwner() : null;
        if (!(owner instanceof Mob mob) || !managedActor(mob)) return;
        Ticket t = ticket(level, mob);
        // 恼鬼可穿墙、另起人口且通常比战局长寿；本模组来袭只允许唤魔者施放尖牙。
        if (t == null || t.phase != Phase.BATTLE || !t.actors.containsKey(mob.getUUID()) || entity instanceof Vex) {
            event.setCanceled(true);
            return;
        }
        if (entity instanceof ThrownPotion potion) {
            // 原版中毒后续伤害不保留施药人，不能在玩家离镇后继续消耗生命值。
            var contents = potion.getItem().get(DataComponents.POTION_CONTENTS);
            if (contents != null && contents.is(Potions.POISON))
                potion.setItem(PotionContents.createItemStack(Items.SPLASH_POTION, Potions.HARMING));
        }
        mark(entity, t);
    }

    @SubscribeEvent
    public static void protectTerrain(EntityMobGriefingEvent event) {
        if (event.getEntity() instanceof Raider raider && managedActor(raider)) event.setCanGrief(false);
    }

    @SubscribeEvent
    public static void splashTarget(MobEffectEvent.Applicable event) {
        Entity source = event.getEffectSource();
        if (source == null || source == event.getEntity() || !source.getPersistentData().hasUUID(TOKEN)
                || !(source.level() instanceof ServerLevel level)) return;
        var t = ticket(level, source);
        var town = t == null ? null : TownSaveData.get(level).findTown(t.route.town());
        if (town == null || t.phase != Phase.BATTLE || !validVictim(event.getEntity(), town)
                || !ForeignWorld.hostilityEnabled() || !engaged(level, town, t))
            event.setResult(MobEffectEvent.Applicable.Result.DO_NOT_APPLY);
    }

    private static boolean charging(Ravager beast) {
        return beast.getStunnedTick() > 0 || beast.getRoarTick() > 0;
    }

    private static void syncCharge(Ravager beast, boolean active) {
        if (beast.level() instanceof ServerLevel level) {
            for (var player : level.getChunkSource().chunkMap.getPlayersWatching(beast))
                TributePackets.ravagerClock(player, beast, active);
        }
    }

    // 新追踪的实体没有历史盾反动画；仅恢复还在进行的战斗。
    @SubscribeEvent
    public static void trackCharge(PlayerEvent.StartTracking event) {
        if (event.getEntity() instanceof ServerPlayer player && event.getTarget() instanceof Ravager beast
                && charging(beast) && managedActor(beast)) {
            var t = ticket(player.serverLevel(), beast);
            if (t != null && t.phase == Phase.BATTLE && !t.mutedRavagers.contains(beast.getUUID())
                    && targetsTown(beast, t.route.town())) TributePackets.ravagerClock(player, beast, true);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void actorTick(EntityTickEvent.Pre event) {
        var e = event.getEntity();
        if (!(e.level() instanceof ServerLevel level) || !e.getPersistentData().hasUUID(TOKEN)) return;
        var t = ticket(level, e);
        if (t == null || e instanceof Mob && !t.actors.containsKey(e.getUUID())
                || !(e instanceof Mob) && t.phase != Phase.BATTLE) {
            e.discard(); event.setCanceled(true); return;
        }
        var town = TownSaveData.get(level).findTown(t.route.town());
        // 无主尖牙原版会退化成不带来源的魔法伤害，必须在它执行攻击前退出。
        if (e instanceof EvokerFangs fangs && (fangs.getOwner() == null || !t.actors.containsKey(fangs.getOwner().getUUID()))) {
            e.discard(); event.setCanceled(true); return;
        }
        if (!ForeignWorld.hostilityEnabled() || town == null || !engaged(level, town, t)) {
            if (e instanceof Mob mob) { mob.setTarget(null); mob.getNavigation().stop(); }
            if (e instanceof Ravager beast && charging(beast) && t.mutedRavagers.add(e.getUUID()))
                syncCharge(beast, false);
            event.setCanceled(true);
        } else if (e instanceof Ravager beast && t.mutedRavagers.remove(e.getUUID()) && charging(beast)) {
            syncCharge(beast, true);
        }
    }

    // Sample crossings, not exact tick equality. Sleeping may skip several thresholds at once.
    static boolean crossedWarning(long previous, long left) {
        if (left <= 0 || previous <= left) return false;
        return previous > 2 * DAY && left <= 2 * DAY || previous > DAY && left <= DAY
                || previous > 1200 && left <= 1200 || previous > 200 && left <= 200;
    }

    private static void notifyReturning(ServerLevel level, Town town, Ticket ticket) {
        if (level.getGameTime() % 20 != 0 || ticket.phase == Phase.WITHDRAW) return;
        var current = new java.util.HashSet<UUID>();
        long left = ticket.phase == Phase.BATTLE ? ticket.remaining : termsRemaining(level, ticket);
        boolean reminder = ticket.phase == Phase.WARNING && crossedWarning(ticket.lastWarningSample, left);
        if (ticket.phase == Phase.WARNING && (ticket.lastWarningSample < 0 || left < ticket.lastWarningSample))
            ticket.lastWarningSample = left;
        String key = switch (ticket.phase) {
            case DEMAND -> "return_demand";
            case WARNING -> "return_warning";
            case BATTLE -> "return_battle";
            default -> throw new IllegalStateException();
        };
        for (ServerPlayer p : presenting(level, town)) {
            current.add(p.getUUID());
            boolean returning = !ticket.nearbyPlayers.contains(p.getUUID());
            if (returning || reminder) {
                if (ticket.phase == Phase.WARNING && left <= 1200) {
                    p.displayClientMessage(Component.translatable(left == 0 ? "town.bmfstown.tribute.warning_due"
                            : "town.bmfstown.tribute.warning_seconds", town.name(), (left + 19) / 20), false);
                } else {
                    p.displayClientMessage(Component.translatable("town.bmfstown.tribute." + key,
                            town.name(), (left + DAY - 1) / DAY, (left + 19) / 20), false);
                }
            }
        }
        ticket.nearbyPlayers.retainAll(current);
        ticket.nearbyPlayers.addAll(current);
    }

    private static void note(ServerLevel level, Town town, String key) {
        for (ServerPlayer player : presenting(level, town))
            player.displayClientMessage(Component.translatable("town.bmfstown.tribute." + key, town.name()), false);
    }
}
