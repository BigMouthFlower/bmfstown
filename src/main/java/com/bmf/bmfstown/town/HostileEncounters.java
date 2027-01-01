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
import net.minecraft.world.entity.raid.Raider;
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
    private static final String AUX = "BmfHostileSummon";
    private static final String TOWN = "BmfHostileTown", TOKEN = "BmfHostileTicket";
    private static final long DAY = 24_000L, NORMAL_WARNING = 3 * DAY, MURDER_WARNING = DAY;

    private static final int ENGAGEMENT_RANGE = 80;
    private HostileEncounters() {}

    public static boolean inPreparation(ServerLevel level,Town town) {
        if(town==null||!ForeignWorld.hostilityEnabled())return false;
        var ticket=HostileEncountersData.get(level).tickets.get(town.id());
        return ticket!=null&&ticket.phase==Phase.WARNING;
    }

    public static boolean inBattle(ServerLevel level, Town town) {
        if (town == null) return false;
        var ticket = HostileEncountersData.get(level).tickets.get(town.id());
        return ticket != null && ticket.phase == Phase.BATTLE && ForeignWorld.hostilityEnabled()
                && engaged(level, town, ticket);
    }

    static boolean isDemandEnvoy(ServerLevel level, LivingEntity living) {
        var t = ticket(level, living);
        var a = t == null ? null : t.actors.get(living.getUUID());
        return t != null && t.phase == Phase.DEMAND && a != null && a.role() == Role.ENVOY;
    }

    public static boolean isRaider(LivingEntity living) {
        if (!(living.level() instanceof ServerLevel level)) return false;
        var t = ticket(level, living);
        var actor = t == null ? null : t.actors.get(living.getUUID());
        return t != null && t.phase == Phase.BATTLE && (actor != null && actor.role() != Role.ENVOY
                || living instanceof Vex && living.getPersistentData().getBoolean(AUX));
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

    /** March toward a loaded combatant; the normal combat selector still owns acquisition and range. */
    public static BlockPos rallyPosition(ServerLevel level, Town town, Resident defender) {
        if (!inBattle(level, town) || !town.containsEntity(defender.blockPosition())) return null;
        var t = HostileEncountersData.get(level).tickets.get(town.id());
        LivingEntity closest = null;
        double best = Double.POSITIVE_INFINITY;
        for (var entry : t.actors.entrySet()) {
            if (entry.getValue().role() == Role.ENVOY || !(level.getEntity(entry.getKey()) instanceof Mob mob)
                    || !mob.isAlive() || ticket(level, mob) != t) continue;
            double distance = defender.distanceToSqr(mob);
            if (distance < best) { best = distance; closest = mob; }
        }
        return closest == null ? null : closest.blockPosition();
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
        if (!site(level, town) || level.players().stream().noneMatch(p -> real(p) && town.containsEntity(p.blockPosition()))) return false;
        for (var row : t.actors.entrySet()) {
            var e = level.getEntity(row.getKey());
            if (e == null || !level.isPositionEntityTicking(e.blockPosition())) return false;
        }
        return true;
    }

    private static boolean canTalk(ServerLevel level, Town town, Ticket t, ServerPlayer player) {
        if (!ForeignWorld.hostilityEnabled() || !site(level, town) || t.phase != Phase.DEMAND
                || termsRemaining(level, t) <= 0 || !town.canManage(player)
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
            var goods = validatedGoods(t);
            int result = collect(level, town, player, goods, true);
            if (result != 0) return result;
            int streak = Math.min(4, data.terms.getOrDefault(t.route, new Terms(0, 0)).consecutive() + 1);
            sendEnvoyHome(level, t, false);
            ForeignLocalChronicle.paidTribute(level, town, t.route.faction(), t.id, player, goods);
              close(level, data, t, streak);
            RaidHudSync.ended(level,town,t,"paid");
            GuideProgress.get(level).discover(player, "envoy");
            return 0;
        } finally {
            t.checkingOut = false;
        }
    }

    public static int refuse(ServerPlayer player, UUID id) {
        var t = openFor(player, id);
        if (t == null) return 1;
        var level = player.serverLevel();
        sendEnvoyHome(level, t, true);
        t.warningReason="refused";
        ForeignLocalChronicle.hostile(level, t.route.town(), t.route.faction(), t.id, "tribute_refused");
        warning(level, HostileEncountersData.get(level), t, false);
        GuideProgress.get(level).discover(player, java.util.List.of("envoy", "raid"));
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
        data.observeDay(day);
        for (Town town : TownSaveData.get(level).allTowns()) {
            if (!site(level, town)) continue;
            if (data.firstGameDay.putIfAbsent(town.id(), day) == null) data.setDirty();
            if (!ForeignWorld.hostilityEnabled() || data.tickets.containsKey(town.id())
                    || day - data.firstGameDay.get(town.id()) < 5 || level.getGameTime() % 200 != 0
                    || presenting(level, town).isEmpty()) continue;
            for (UUID faction : world.factions.keySet()) {
                var rate = data.terms.get(new HostileEncountersData.Route(town.id(), faction));
                if (!ForeignWorld.raidEligible(level,town,faction)) continue;
                Long sourceDue=data.nextActionDay.get(faction);
                if (sourceDue==null) {
                    // Existing negotiated deadlines take precedence over computing an initial delay on upgrade.
                    long due=data.terms.entrySet().stream().filter(e->e.getKey().faction().equals(faction))
                            .mapToLong(e->e.getValue().dueDay()).max().orElseGet(()->day+HostileReadiness.days(world,faction,0,0));
                    data.nextActionDay.put(faction,due); data.setDirty(); sourceDue=due;
                }
                if (day>=sourceDue && (rate==null || day>=rate.dueDay())
                        && data.tickets.values().stream().noneMatch(t->t.route.faction().equals(faction))
                        && open(level,town,faction)) break;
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
        return town.isMember(player.getUUID());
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
        envoy.setEnvoyFaction(ForeignVisitsData.get(level).world.name(ForeignVisitsData.get(level), t.route.faction(), ""));
        envoy.setNoAi(true);
        data.tickets.put(town.id(), t);
        if (!level.addFreshEntity(envoy) || shipment.person() != null && !ForeignWorld.bindExpedition(level, shipment, envoy.getUUID())) {
            close(level, data, t, -1);
            return false;
        }
        ForeignLocalChronicle.hostile(level, town.id(), faction, t.id, "envoy_arrived");
        data.setDirty();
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

    private static void sendEnvoyHome(ServerLevel level, Ticket t, boolean fleeing) {
        if (t.expedition == null) return;
        for (var entry : List.copyOf(t.actors.entrySet())) {
            if (entry.getValue().role() != Role.ENVOY) continue;
            var home = new ForeignWorld.Returning(t.route.town(), t.id, t.expedition, fleeing);
            if (!ForeignWorld.startReturn(ForeignVisitsData.get(level), entry.getKey(), home)) continue;
            t.expedition = null;
            t.actors.remove(entry.getKey());
            if (level.getEntity(entry.getKey()) instanceof Resident r) EnvoyRoad.begin(r);
            return;
        }
    }

    private static boolean finishReturning(ServerLevel level, Resident r, boolean died) {
        var data = ForeignVisitsData.get(level);
        var home = data.world.returning.get(r.getUUID());
        return home != null && home.battle().equals(r.getPersistentData().getUUID(TOKEN))
                && ForeignWorld.finishReturn(data, r.getUUID(), home, died ? null : archive(r), died, today(level));
    }

    private static void warning(ServerLevel level, HostileEncountersData data, Ticket t, boolean killed) {
        if (t.phase != Phase.DEMAND) return;
        switchToWarning(level, data, t, killed, calendarTime(level));
    }

    private static void switchToWarning(ServerLevel level, HostileEncountersData data, Ticket t,
                                        boolean killed, long beginsAt) {
        if (killed) {
            t.warningReason="killed";
            ForeignLocalChronicle.hostile(level, t.route.town(), t.route.faction(), t.id, "envoy_killed");
        }
        if ("expired".equals(t.warningReason))
            ForeignLocalChronicle.hostile(level, t.route.town(), t.route.faction(), t.id, "tribute_expired");
        t.phase = Phase.WARNING;
        t.deadline = beginsAt + (killed ? MURDER_WARNING : NORMAL_WARNING);
        t.warningDuration = killed ? MURDER_WARNING : NORMAL_WARNING;
        t.remaining = 0;
        if (!killed) sendEnvoyHome(level, t, false);
        for (UUID id : List.copyOf(t.actors.keySet())) removeActor(level, t, id, killed);
        data.setDirty();
    }

    private static void update(ServerLevel level, HostileEncountersData data, Town town, Ticket t) {
        if (!ForeignWorld.hostilityEnabled()) return;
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
                t.warningReason="expired";
                switchToWarning(level, data, t, false, t.deadline);
            }
            if (t.phase == Phase.WARNING && termsRemaining(level, t) == 0
                    && level.getGameTime() % 40 == 0 && engaged(level, town, t)) launch(level, data, town, t);
            return;
        }
        if (!engaged(level, town, t)) return;
        if (t.remaining > 0) { t.remaining--; data.setDirty(); }
        // 先判定重创与到时，不能在结算刻再派一次近战指令。
        if (t.phase == Phase.BATTLE) {
            if (t.initial > 0 && (t.casualties >= t.initial || t.initial >= 3 && t.casualties * 2 >= t.initial)) {
                victory(level, data, town, t);
            } else if (t.actors.isEmpty() && t.pendingSeats.isEmpty()) {
                if(t.undeployed>0) formationFailed(level,data,town,t);
                else close(level, data, t, 0); // 行政移除或切和平不是实际阵亡，也不冒充守胜。
            } else if (t.remaining == 0 || level.getDifficulty() == net.minecraft.world.Difficulty.PEACEFUL) {
                withdraw(level, data, t);
            } else if (level.getGameTime() % 20 == 0) {
                if (!t.pendingSeats.isEmpty() && level.getGameTime() % 40 == 0) launch(level,data,town,t);
                if (t.phase == Phase.BATTLE) orderRaiders(level, town, t);
            }
        } else if (t.phase == Phase.WITHDRAW) {
            if (level.getGameTime() % 20 == 0) orderWithdrawal(level, data, town, t);
            if (t.remaining == 0 || t.actors.isEmpty()) close(level, data, t, 0);
        }
    }

    static void launch(ServerLevel level, HostileEncountersData data, Town town, Ticket t) {
        if (level.getDifficulty() == net.minecraft.world.Difficulty.PEACEFUL) return;
        if (t.phase != Phase.WARNING && t.phase != Phase.BATTLE) return;
        if (t.initial == 0) {
            var forces = HostileReadiness.supply(ForeignWorld.raidForces(level, t.route.faction()),ForeignVisitsData.get(level),t.route.faction());
            var lease = forces.hired() == 0 ? null : ForeignWorld.startExpedition(level,t.route.faction(),true);
            if (lease == null && forces.hired() > 0) lease = ForeignWorld.startExpedition(level,t.route.faction(),false);
            if (lease == null) { failedPass(level,data,town,t); return; }
            t.expedition = lease;
            t.leaderSeats = lease.person() == null ? 0 : 1;
            t.nativeSeats = forces.natives();
            t.initial = forces.total(t.leaderSeats == 1);
            t.reserveLeader = lease.archive();
            t.pendingSeats.set(0,t.initial);
            data.setDirty();
        }
        if (t.pendingSeats.isEmpty()) return;
        var sites = staging(level,town,t);
        if (sites == null) {
            // Only reached on an actual in-town player's active tactical clock. No player: wait indefinitely without penalty.
            t.waitingForExterior=true;
            if (++t.exteriorWaits>=30) finishAssembly(level,data,town,t);
            data.setDirty();
            return;
        }
        t.waitingForExterior=false;
        t.exteriorWaits=0;
        int before = t.pendingSeats.cardinality();
        int hiredStart = t.leaderSeats+t.nativeSeats;
        int beastSeat = hiredStart+4;
        // Place the widest actor first where possible; its failure never holds up the smaller units.
        if (t.pendingSeats.get(beastSeat)) admit(level,t,beastSeat,sites.beast);
        var small = sites.small.iterator();
        for (int i=t.pendingSeats.nextSetBit(0);i>=0 && small.hasNext();i=t.pendingSeats.nextSetBit(i+1)) {
            if (i==beastSeat) continue;
            admit(level,t,i,small.next());
        }
        if (before==t.pendingSeats.cardinality()) { failedPass(level,data,town,t); return; }
        t.admissionAttempts = 0;
        if (t.phase==Phase.WARNING) {
            t.phase=Phase.BATTLE;
            ForeignLocalChronicle.hostile(level, t.route.town(), t.route.faction(), t.id, "raid_started");
            t.deadline=Long.MIN_VALUE;
            t.remaining=RaidForces.battleTicks(t.initial);
        }
        data.setDirty();
    }

    private static void admit(ServerLevel level, Ticket t, int seat, BlockPos pos) {
        if (pos==null) return;
        Role role = seat<t.leaderSeats ? Role.LEADER : seat<t.leaderSeats+t.nativeSeats ? Role.NATIVE : Role.MERCENARY;
        Mob actor;
        if (role==Role.MERCENARY) actor=recruit(level,pos,mercenaryType(seat-t.leaderSeats-t.nativeSeats));
        else {
            actor=ForeignVisits.newResident(level,pos,role==Role.LEADER ? t.reserveLeader : null);
            if(actor!=null && role==Role.NATIVE) actor.setItemSlot(EquipmentSlot.MAINHAND,new ItemStack(Items.STONE_SWORD));
        }
        if(actor==null) return;
        prepareActor(actor,t,role);
        if(!level.addFreshEntity(actor)) {t.actors.remove(actor.getUUID());return;}
        if(role==Role.LEADER && (t.expedition==null || !ForeignWorld.bindExpedition(level,t.expedition,actor.getUUID()))) {
            t.actors.remove(actor.getUUID());
            actor.discard();
            return;
        }
        if(role==Role.LEADER) t.reserveLeader=null;
        t.pendingSeats.clear(seat);
    }

    private static void failedPass(ServerLevel level,HostileEncountersData data,Town town,Ticket t) {
        data.setDirty();
        if (++t.admissionAttempts < Math.max(15,(t.stagingChunks.size()+7)/8)) return;
        finishAssembly(level,data,town,t);
    }

    private static void finishAssembly(ServerLevel level,HostileEncountersData data,Town town,Ticket t) {
        if(t.phase!=Phase.BATTLE) { formationFailed(level,data,town,t); return; }
        t.undeployed+=t.pendingSeats.cardinality();
        t.pendingSeats.clear();
        t.reserveLeader=null;
        t.waitingForExterior=false;
        if(t.actors.isEmpty()) formationFailed(level,data,town,t);
    }

    private static void formationFailed(ServerLevel level,HostileEncountersData data,Town town,Ticket t) {
        RaidHudSync.ended(level,town,t,"failed");
        if (t.actors.isEmpty()) close(level,data,t,0);
        else withdraw(level,data,t);
    }

    /** Every contract is counted independently of the number of residents sent.
     * The first five contracts introduce one vanilla role each; further contracts add infantry. */
    static EntityType<? extends Raider> mercenaryType(int seat) {
        return switch (seat) {
            case 0 -> EntityType.PILLAGER;
            case 1 -> EntityType.VINDICATOR;
            case 2 -> EntityType.WITCH;
            case 3 -> EntityType.EVOKER;
            case 4 -> EntityType.RAVAGER;
            default -> seat % 2 == 0 ? EntityType.VINDICATOR : EntityType.PILLAGER;
        };
    }

    static Raider recruit(ServerLevel level, BlockPos pos, EntityType<? extends Raider> type) {
        if (type == EntityType.RAVAGER && !ravagerFits(level, pos)) return null;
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

    private record Xz(BlockPos lo, BlockPos hi) {
        int distance(int x, int z) {
            return Math.max(Math.max(lo.getX() - x, x - hi.getX()), Math.max(lo.getZ() - z, z - hi.getZ()));
        }
        boolean touchesBelt(net.minecraft.world.level.ChunkPos c) {
            return c.getMaxBlockX() >= lo.getX()-12 && c.getMinBlockX() <= hi.getX()+12
                    && c.getMaxBlockZ() >= lo.getZ()-12 && c.getMinBlockZ() <= hi.getZ()+12
                    && !(c.getMinBlockX() >= lo.getX() && c.getMaxBlockX() <= hi.getX()
                    && c.getMinBlockZ() >= lo.getZ() && c.getMaxBlockZ() <= hi.getZ());
        }
    }
    private record Staging(List<BlockPos> small, BlockPos beast) {}
    private static Staging staging(ServerLevel level, Town town, Ticket t) {
        var bounds = new ArrayList<Xz>();
        bounds.add(new Xz(town.min(),town.max()));
        for (var z : town.townBlocks()) bounds.add(new Xz(z.min(),z.max()));
        // Cache the exterior strip, not every spawn position. Each actual query rechecks ticking.
        var chunks=t.stagingChunks;
        if (level.getGameTime() >= t.nextStagingScan || t.nextStagingScan == 0) {
            chunks.clear();
            var cm=(com.bmf.bmfstown.mixin.RaidLoadedChunksAccessor)level.getChunkSource().chunkMap;
            for(var holder:cm.bmfstown$loadedForRaid()) {
                var c=holder.getPos();
                if(bounds.stream().anyMatch(b->b.touchesBelt(c)) && level.isPositionEntityTicking(c.getWorldPosition())) chunks.add(c);
            }
            chunks.sort(java.util.Comparator.comparingLong(c -> c.toLong()));
            t.nextStagingScan=level.getGameTime()+200;
        }
        if(chunks.isEmpty()) return null;
        int pass=t.searchPass++;
        int start=Math.floorMod(t.id.hashCode()+pass*8,chunks.size());
        int first=Math.floorMod(t.id.hashCode()+pass*19,256);
        int need=t.pendingSeats.cardinality();
        boolean needBeast=t.pendingSeats.get(t.leaderSeats+t.nativeSeats+4);
        BlockPos beast=null;
        boolean anyTicking=false;
        var small=new ArrayList<BlockPos>();
        var protectedTowns=TownSaveData.get(level).allTowns().stream().filter(other -> other.dimension().equals(town.dimension())).toList();
        for(int j=0;j<Math.min(8,chunks.size());j++){
            var c=chunks.get((start+j)%chunks.size());
            if(!level.isPositionEntityTicking(c.getWorldPosition()))continue;
            anyTicking=true;
            for(int k=0;k<256;k++){
                int col=(first+73*k)&255;
                int x=c.getMinBlockX()+(col&15),z=c.getMinBlockZ()+(col>>>4);
                int dist=Integer.MAX_VALUE;
                for(var b:bounds)dist=Math.min(dist,b.distance(x,z));
                if(dist<4 || dist>12)continue;
                var p=landing(level,new BlockPos(x,0,z),protectedTowns);
                if(p==null)continue;
                if(needBeast && beast==null && ravagerFits(level,p)) {
                    beast=p;
                    small.removeIf(q -> Math.abs(q.getX()-p.getX())<=1 && Math.abs(q.getZ()-p.getZ())<=1);
                } else if(small.size()<need && (beast==null || Math.abs(beast.getX()-x)>1 || Math.abs(beast.getZ()-z)>1)) {
                    var box=EntityType.VINDICATOR.getSpawnAABB(x+.5,p.getY(),z+.5);
                    if(level.noCollision(box) && level.getEntitiesOfClass(LivingEntity.class,box).isEmpty())small.add(p);
                }
                if((!needBeast || beast!=null) && small.size() >= need-(needBeast?1:0)) return new Staging(small,beast);
            }
        }
        return anyTicking ? new Staging(small,beast) : null;
    }

    private static BlockPos landing(ServerLevel level, BlockPos column, List<Town> protectedTowns) {
        var p=level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,column);
        if(!safe(level,p)) return null;
        // townAt uses three-dimensional protection bounds. Entry must also exclude roofs and
        // cellars vertically outside ANY same-dimension registered town or town extension.
        for(var other:protectedTowns) if(other.containsEntity(p)) return null;
        return p.immutable();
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
            if (actor instanceof net.minecraft.world.entity.monster.Witch && actor.getTarget() instanceof Raider ally
                    && ally.isAlive() && ally.getHealth() < ally.getMaxHealth() && ticket(level, ally) == t) continue;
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
                    if (level.isPositionEntityTicking(pos)) com.bmf.bmfstown.entity.LandGait.to(actor, pos.getX() + .5, pos.getY(), pos.getZ() + .5);
                }
                continue;
            }
            if (target == null) {
                actor.setTarget(null);
                com.bmf.bmfstown.entity.LandGait.to(actor, t.rally.getX() + .5, t.rally.getY(), t.rally.getZ() + .5);
                continue;
            }
            actor.setTarget(target);
            if (actor.getType() == EntityType.EVOKER && (!actor.hasLineOfSight(target) || actor.distanceToSqr(target) > 144)) {
                // 原版唤魔者没有追击 Goal，且尖牙可能穿墙；先寻路取得视野。
                com.bmf.bmfstown.entity.LandGait.to(actor, target);
            } else if (actor instanceof Resident) {
                actor.getLookControl().setLookAt(target);
                if (actor.distanceToSqr(target) <= 6.25 && actor.hasLineOfSight(target)) actor.doHurtTarget(target);
                else com.bmf.bmfstown.entity.LandGait.to(actor, target);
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
        ForeignLocalChronicle.hostile(level, town.id(), t.route.faction(), t.id, "raid_won");
        Chronicle.add(level, town.id(), "hostile:defended:" + t.id, "冲突",
                "「" + town.name() + "」击退了外镇来袭。", null, null);
        com.bmf.bmfstown.entity.RaidCelebration.start(level,town,t.id);
        GuideProgress.get(level).discoverWitnesses(presenting(level, town), "raid");
    }

    private static void withdraw(ServerLevel level, HostileEncountersData data, Ticket t) {
        t.pendingSeats.clear();
        t.reserveLeader=null;
        RaidHudSync.ended(level, TownSaveData.get(level).findTown(t.route.town()), t, t.won ? "won" : "withdrew");
        t.phase = Phase.WITHDRAW;
        if (!t.won) ForeignLocalChronicle.hostile(level, t.route.town(), t.route.faction(), t.id, "raid_withdrew");
        t.remaining = 400;
        for (UUID id : t.actors.keySet()) if (level.getEntity(id) instanceof Mob mob) standDown(mob);
        data.setDirty();
    }

    // 仅限由外镇战局接管移动的领队与撤退队员。保留浮水，不保留独立攻击和日常漫步。
    static void standDown(Mob mob) {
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
                if (level.hasChunkAt(pos)) com.bmf.bmfstown.entity.LandGait.to(actor, away.x, away.y, away.z);
                actor.setTarget(null);
            }
        }
    }

    private static void close(ServerLevel level, HostileEncountersData data, Ticket t, int streak) {
        for (UUID id : List.copyOf(t.actors.keySet())) removeActor(level, t, id, false);
        finishExpedition(level, t, null, false);
        data.tickets.remove(t.route.town(), t);
        if (streak >= 0) {
            long due=today(level)+HostileReadiness.days(ForeignVisitsData.get(level),t.route.faction(),Math.max(0,t.initial-t.undeployed),t.casualties);
            data.terms.put(t.route,new Terms(streak,due)); data.nextActionDay.put(t.route.faction(),due);
        }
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
            if (actor.role() == Role.LEADER && (!t.actors.isEmpty() || !t.pendingSeats.isEmpty())) {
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
        if (entity instanceof Resident r && finishReturning(level, r, true)) return;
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
        if (actor instanceof Resident r && finishReturning(level, r, false)) return;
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
                    || !engaged(level, town, outgoing) || !validVictim(event.getEntity(), town)) {
                event.setCanceled(true);
                return;
            }
        } else if (direct != null && direct.getPersistentData().hasUUID(TOKEN)) {
            event.setCanceled(true);
            return;
        }
        var incoming = ticket(level, event.getEntity());
        if (incoming != null && incoming.actors.containsKey(event.getEntity().getUUID())) { // 使者留在加载区也不能在本镇最后一位玩家离场后被杀。
            var town = TownSaveData.get(level).findTown(incoming.route.town());
            if (!ForeignWorld.hostilityEnabled() || town == null || !engaged(level, town, incoming)) event.setCanceled(true);
        }
    }

    private static boolean validVictim(LivingEntity victim, Town town) {
        return victim instanceof Resident r && town.id().equals(r.getIdentity().townId())
                || victim instanceof ServerPlayer p && real(p) && town.containsEntity(p.blockPosition());
    }

    /** Restrict collateral effects to the battle, not vanilla entities or their ordinary goals. */
    public static boolean permitsCollateral(Entity source, LivingEntity victim, boolean mayHelpRaiders) {
        if (!source.getPersistentData().hasUUID(TOKEN) || !(source.level() instanceof ServerLevel level)) return true;
        var t = ticket(level, source);
        var town = t == null ? null : TownSaveData.get(level).findTown(t.route.town());
        return t != null && t.phase == Phase.BATTLE && town != null && ForeignWorld.hostilityEnabled()
                && engaged(level, town, t) && (validVictim(victim, town)
                || mayHelpRaiders && ticket(level, victim) == t);
    }

    private static final class BattleHealers extends net.minecraft.world.entity.ai.goal.target.NearestHealableRaiderTargetGoal<Raider> {
        BattleHealers(net.minecraft.world.entity.monster.Witch witch) {
            super(witch, Raider.class, true, ally -> ally != null && ally.getType() != EntityType.WITCH
                    && ally instanceof Raider && managedActor(ally) && witch.level() instanceof ServerLevel level
                    && ticket(level, witch) != null && ticket(level, ally) == ticket(level, witch));
        }
        @Override public boolean canUse() {
            if (getCooldown() > 0 || !mob.getRandom().nextBoolean() || !isRaider(mob)) return false;
            findTarget();
            return target != null;
        }
    }

    static UUID boundPoison(Entity source, LivingEntity target) {
        if (source == null || !(target.level() instanceof ServerLevel level)) return null;
        var t = ticket(level, source);
        return t != null && poisonActive(level, t.id, target) ? t.id : null;
    }

    private static Ticket byId(ServerLevel level, UUID id) {
        for (var t : HostileEncountersData.get(level).tickets.values()) if (t.id.equals(id)) return t;
        return null;
    }

    static boolean poisonPending(ServerLevel level, UUID id) {
        var t = byId(level, id);
        return t != null && t.phase == Phase.BATTLE;
    }

    static boolean poisonActive(ServerLevel level, UUID id, LivingEntity victim) {
        var t = byId(level, id);
        var town = t == null ? null : TownSaveData.get(level).findTown(t.route.town());
        return t != null && t.phase == Phase.BATTLE && town != null && validVictim(victim, town)
                && ForeignWorld.hostilityEnabled() && engaged(level, town, t);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void scopeTargets(net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent e) {
        var next = e.getNewAboutToBeSetTarget();
        if (next == null || !(e.getEntity() instanceof Mob mob) || !managedActor(mob)
                || !(mob.level() instanceof ServerLevel level)) return;
        var t = ticket(level, mob);
        var town = t == null ? null : TownSaveData.get(level).findTown(t.route.town());
        boolean healAlly = mob instanceof net.minecraft.world.entity.monster.Witch
                && next instanceof Raider && ticket(level, next) == t;
        if (town == null || t.phase != Phase.BATTLE || !engaged(level, town, t)
                || !healAlly && !validVictim(next, town)) e.setCanceled(true);
    }

    @SubscribeEvent
    public static void projectileJoin(EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        Entity entity = event.getEntity();
        if (entity instanceof Mob actor && managedActor(actor)) {
            // 原版重载时重建 Goal；同一支军队不得又被原版村庄袭击征召或跨镇自行选敌。
            if (actor instanceof Raider raider) {
                raider.setCanJoinRaid(false);
                if (raider instanceof net.minecraft.world.entity.monster.Witch witch) {
                    var access = (com.bmf.bmfstown.mixin.WitchHealerAccessor) witch;
                    if (!(access.bmfstown$getHealer() instanceof BattleHealers)) {
                        witch.targetSelector.removeGoal(access.bmfstown$getHealer());
                        var healing = new BattleHealers(witch);
                        access.bmfstown$setHealer(healing);
                        witch.targetSelector.addGoal(2, healing);
                    }
                }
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
        if (t == null || t.phase != Phase.BATTLE || !t.actors.containsKey(mob.getUUID())) {
            event.setCanceled(true);
            return;
        }
        if (entity instanceof Vex) {
            entity.getPersistentData().putBoolean(AUX, true);
            entity.getPersistentData().putUUID("BmfHostileCaster", mob.getUUID());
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
        if (town == null || t.phase != Phase.BATTLE || !(validVictim(event.getEntity(), town)
                || event.getEffectInstance().getEffect().value().isBeneficial() && ticket(level, event.getEntity()) == t)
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
        if (e instanceof LivingEntity living && living.isDeadOrDying()) return;
        if (e instanceof Resident resident) {
            var foreign = ForeignVisitsData.get(level);
            var home = foreign.world.returning.get(e.getUUID());
            if (home != null && home.battle().equals(e.getPersistentData().getUUID(TOKEN))) {
                resident.setEnvoyFaction(foreign.world.name(foreign, home.contract().faction(), ""));
                if (EnvoyRoad.walk(level, resident, TownSaveData.get(level).findTown(home.host()), home.fleeing())) {
                    finishReturning(level, resident, false);
                    resident.discard();
                    event.setCanceled(true);
                }
                return;
            }
            if (t != null && t.phase == Phase.DEMAND && t.actors.containsKey(e.getUUID())) {
                resident.setEnvoyFaction(foreign.world.name(foreign, t.route.faction(), ""));
                if (resident.tickCount % 5 == 0) {
                    var viewer = level.getNearestPlayer(resident, 12);
                    if (viewer != null && resident.hasLineOfSight(viewer)) {
                        resident.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, viewer.getEyePosition());
                        resident.setYHeadRot(resident.getYRot());
                        resident.setYBodyRot(net.minecraft.util.Mth.approachDegrees(resident.yBodyRot, resident.getYRot(), 20));
                    }
                }
            }
        }
        boolean auxiliary = e instanceof Vex && e.getPersistentData().getBoolean(AUX);
        if (t == null || e instanceof Mob && !auxiliary && !t.actors.containsKey(e.getUUID())
                || (auxiliary || !(e instanceof Mob)) && t.phase != Phase.BATTLE) {
            e.discard(); event.setCanceled(true); return;
        }
        var town = TownSaveData.get(level).findTown(t.route.town());
        if (auxiliary && e instanceof Vex vex && vex.getOwner() == null && e.getPersistentData().hasUUID("BmfHostileCaster")
                && level.getEntity(e.getPersistentData().getUUID("BmfHostileCaster")) instanceof Mob owner
                && ticket(level, owner) == t) vex.setOwner(owner);
        if (!ForeignWorld.hostilityEnabled() || town == null || !engaged(level, town, t)) {
            if (e instanceof Mob mob) { mob.setTarget(null); mob.getNavigation().stop(); }
            if (e instanceof Ravager beast && charging(beast) && t.mutedRavagers.add(e.getUUID()))
                syncCharge(beast, false);
            event.setCanceled(true);
        } else if (e instanceof Ravager beast && t.mutedRavagers.remove(e.getUUID()) && charging(beast)) {
            syncCharge(beast, true);
        }
    }

}
