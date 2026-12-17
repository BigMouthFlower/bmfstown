package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.calendar.TownCalendar;
import com.bmf.bmfstown.entity.domain.MemoryState;
import com.bmf.bmfstown.entity.domain.ResidentSnapshot;
import com.bmf.bmfstown.entity.profile.Perks;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.SkillType;
import com.bmf.bmfstown.entity.profile.TraitType;
import com.bmf.bmfstown.preference.PreferenceMasquerade;
import com.bmf.bmfstown.town.Town;
import com.bmf.bmfstown.town.TownSaveData;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingShieldBlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class AdvancedTraitsTests {
    private static final String ROOM = "fireworkstests.room13x6x11";
    private static final String RED = "bmfstown:color/minecraft/red";
    private static final String RAIN = "bmfstown:weather/bmfstown/rain";
    private static final String APPLE = "bmfstown:food/item/minecraft/apple";

    private static Resident spawn(GameTestHelper h, int x, TraitType trait, UUID town) {
        Resident r = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(x, 1, 5));
        r.setNoAi(true);
        r.getTraitState().setTraitForCommand(trait);
        r.getIdentity().setTownId(town);
        r.getStatus().setMood(40);
        return r;
    }

    private static Town town(GameTestHelper h) {
        var level = h.getLevel();
        var town = new Town(UUID.randomUUID(), "ShieldTown", "GameTest", level.dimension().location().toString(),
                h.absolutePos(new BlockPos(1, 0, 1)), h.absolutePos(new BlockPos(11, 4, 9)));
        TownSaveData.get(level).add(town);
        return town;
    }

    @GameTest(template = ROOM)
    public static void selflessSelectsNearestAndCooldownDoesNotChain(GameTestHelper h) {
        var town = town(h);
        var level = h.getLevel();
        try {
            Resident target = spawn(h, 4, null, town.id());
            Resident near = spawn(h, 5, TraitType.SELFLESS, town.id());
            Resident far = spawn(h, 7, TraitType.SELFLESS, town.id());
            var enemy = h.spawn(EntityType.ZOMBIE, new BlockPos(2, 1, 5));
            enemy.setNoAi(true);
            var source = level.damageSources().mobAttack(enemy);
            var armor = new ItemStack(Items.DIAMOND_CHESTPLATE);
            target.setItemSlot(EquipmentSlot.CHEST, armor);
            target.hurt(source, 8F);
            h.assertTrue(target.getHealth() == 20F && target.getItemBySlot(EquipmentSlot.CHEST).getDamageValue() == 0
                    && near.getHealth() == 16F && far.getHealth() == 20F,
                    "先截住真实伤害，不扣受护者护甲；最近舍己者承担一半，另一人不二次承担");
            h.assertTrue(near.lifeEmote() != 0, "承担者在受伤状态仍显示蓝闪反馈");
            target.invulnerableTime = 0;
            target.hurt(source, 8F);
            h.assertTrue(target.getHealth() == 20F && near.getHealth() == 16F && far.getHealth() == 16F,
                    "同一游戏刻，已用的冷却不可重入，改由另一可用者承担一次");
            target.invulnerableTime = 0;
            target.hurt(source, 8F);
            h.assertTrue(target.getHealth() < 20F && near.getHealth() == 16F && far.getHealth() == 16F,
                    "全冷却时保留正常原伤害");
        } finally {
            TownSaveData.get(level).remove(town.id().toString(), null);
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void selflessUsesExactDistanceAndSavedDeadline(GameTestHelper h) {
        var town = town(h);
        var level = h.getLevel();
        try {
            Resident target = spawn(h, 4, null, town.id());
            Resident guard = spawn(h, 9, TraitType.SELFLESS, town.id());
            var attacker = h.spawn(EntityType.ZOMBIE, new BlockPos(2, 1, 5));
            attacker.setNoAi(true);
            var hit = level.damageSources().mobAttack(attacker);
            var origin = target.position();
            guard.moveTo(origin.add(5, .25, 0));
            target.hurt(hit, 4F);
            h.assertTrue(target.getHealth() == 16F && guard.getHealth() == 20F,
                    "水平五格但三维距离超过五格，不应代受");
            guard.moveTo(origin.add(5, 0, 0));
            target.invulnerableTime = 0;
            target.hurt(hit, 4F);
            String deadline = "bmfstown:selfless_ready_at";
            long now = level.getGameTime();
            h.assertTrue(target.getHealth() == 16F && guard.getHealth() == 18F
                    && guard.getPersistentData().getLong(deadline) == now + 200,
                    "五格整应代受半伤，成功才记满二百刻");
            guard.load(guard.saveWithoutId(new CompoundTag()));
            h.assertTrue(guard.getPersistentData().getLong(deadline) == now + 200,
                    "承担者重载不可刷新或清空冷却");
            // 只移动本人的绝对期限，不篡改全服游戏时钟。两次均清掉原版伤害无敌刻。
            guard.getPersistentData().putLong(deadline, now + 1);
            target.invulnerableTime = guard.invulnerableTime = 0;
            target.hurt(hit, 4F);
            h.assertTrue(target.getHealth() == 12F && guard.getHealth() == 18F,
                    "期限前一刻必须由原目标承受");
            guard.getPersistentData().putLong(deadline, now);
            target.invulnerableTime = guard.invulnerableTime = 0;
            target.hurt(hit, 4F);
            h.assertTrue(target.getHealth() == 12F && guard.getHealth() == 16F
                    && guard.getPersistentData().getLong(deadline) == now + 200,
                    "到期当刻即可再次代受且按成功时刻重新计时");
        } finally {
            TownSaveData.get(level).remove(town.id().toString(), null);
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void nearestGuardianWhoseHurtWindowRejectsIsNotAvailable(GameTestHelper h) {
        var town = town(h);
        var level = h.getLevel();
        try {
            Resident target = spawn(h, 4, null, town.id());
            Resident nearest = spawn(h, 5, TraitType.SELFLESS, town.id());
            Resident second = spawn(h, 7, TraitType.SELFLESS, town.id());
            var enemy = h.spawn(EntityType.ZOMBIE, new BlockPos(2, 1, 5));
            enemy.setNoAi(true);
            var hit = level.damageSources().mobAttack(enemy);
            nearest.hurt(level.damageSources().fall(), 7F);
            h.assertTrue(nearest.getHealth() == 13F && nearest.invulnerableTime > 10,
                    "前置：最近者的受击窗口拒绝预计的半伤 4");
            target.hurt(hit, 8F);
            h.assertTrue(target.getHealth() == 20F && nearest.getHealth() == 13F && second.getHealth() == 16F,
                    "最近者窗口拒绝时次近可用者真实承担一次，不能吞伤也不能让守护失效");
            target.invulnerableTime = 0;
            nearest.invulnerableTime = 0;
            target.hurt(hit, 8F);
            h.assertTrue(target.getHealth() == 20F && nearest.getHealth() == 9F && second.getHealth() == 16F,
                    "最近者只因本次窗口不可用，未被错误消费长期冷却");
        } finally {
            TownSaveData.get(level).remove(town.id().toString(), null);
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void selflessDoesNotEatFailedOrFullyBlockedDamage(GameTestHelper h) {
        var town = town(h);
        var level = h.getLevel();
        try {
            Resident target = spawn(h, 4, null, town.id());
            Resident guard = spawn(h, 5, TraitType.SELFLESS, town.id());
            // Nearby but unrelated; environmental injury is not a combat attack.
            Resident outside = spawn(h, 6, null, UUID.randomUUID());
            var enemy = h.spawn(EntityType.ZOMBIE, new BlockPos(2, 1, 5));
            enemy.setNoAi(true);
            var source = level.damageSources().mobAttack(enemy);
            outside.hurt(source, 4F);
            h.assertTrue(outside.getHealth() == 16F && guard.getHealth() == 20F, "不替外镇人承担");
            target.hurt(level.damageSources().fall(), 2F);
            h.assertTrue(target.getHealth() == 18F && guard.getHealth() == 20F, "非战斗不截获");
            target.invulnerableTime = 0;
            Consumer<LivingShieldBlockEvent> blocker = e -> {
                if (e.getEntity() == target) e.setBlocked(true);
            };
            NeoForge.EVENT_BUS.addListener(LivingShieldBlockEvent.class, blocker);
            try { target.hurt(source, 8F); }
            finally { NeoForge.EVENT_BUS.unregister(blocker); }
            h.assertTrue(target.getHealth() == 18F && guard.getHealth() == 20F, "完全格挡时没有要转移的实际伤害");
            target.invulnerableTime = 0;
            guard.setInvulnerable(true);
            target.hurt(source, 4F);
            h.assertTrue(target.getHealth() == 14F && guard.getHealth() == 20F, "承担者无敌不吞原伤害");
            guard.setInvulnerable(false);
            target.invulnerableTime = 0;
            Consumer<LivingIncomingDamageEvent> cancelled = e -> {
                if (e.getEntity() == guard) e.setCanceled(true);
            };
            NeoForge.EVENT_BUS.addListener(LivingIncomingDamageEvent.class, cancelled);
            try { target.hurt(source, 4F); }
            finally { NeoForge.EVENT_BUS.unregister(cancelled); }
            h.assertTrue(target.getHealth() == 10F && guard.getHealth() == 20F, "承担被取消时原伤害照常且无冷却");
            target.invulnerableTime = 0;
            guard.setHealth(1F);
            int[] deaths = {0};
            Consumer<LivingDeathEvent> origin = e -> {
                if (e.getEntity() == guard && e.getSource().getEntity() == enemy) deaths[0]++;
            };
            NeoForge.EVENT_BUS.addListener(LivingDeathEvent.class, origin);
            try { target.hurt(source, 4F); }
            finally { NeoForge.EVENT_BUS.unregister(origin); }
            h.assertTrue(target.getHealth() == 10F && guard.getHealth() <= 0F && deaths[0] == 1,
                    "低血不跳过，真实牺牲保留原攻击者和单次死亡");
        } finally {
            TownSaveData.get(level).remove(town.id().toString(), null);
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void selflessRecipientArmorAndAbsorptionPayTheActualCost(GameTestHelper h) {
        var town = town(h);
        var level = h.getLevel();
        Resident target = spawn(h, 4, null, town.id());
        Resident guard = spawn(h, 5, TraitType.SELFLESS, town.id());
        guard.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.DIAMOND_CHESTPLATE));
        guard.getAttribute(Attributes.MAX_ABSORPTION).setBaseValue(10D);
        guard.setAbsorptionAmount(10F);
        var enemy = h.spawn(EntityType.ZOMBIE, new BlockPos(2, 1, 5));
        enemy.setNoAi(true);
        h.runAfterDelay(2, () -> {
            try {
                var hit = level.damageSources().mobAttack(enemy);
                // setItemSlot 之后等待原版 detectEquipmentUpdates 使护甲属性生效。
                int armor = guard.getArmorValue();
                float armorToughness = (float) guard.getAttributeValue(Attributes.ARMOR_TOUGHNESS);
                float cost = net.minecraft.world.damagesource.CombatRules.getDamageAfterAbsorb(
                        guard, 4F, hit, armor, armorToughness);
                h.assertTrue(armor > 0 && cost > 0 && cost < 4F && guard.getAbsorptionAmount() == 10F,
                        "前置：实际护甲属性和吸收盾已生效：" + armor + "/" + cost + "/" + guard.getAbsorptionAmount());
                target.hurt(hit, 8F);
                h.assertTrue(target.getHealth() == 20F && guard.getHealth() == 20F
                                && guard.getItemBySlot(EquipmentSlot.CHEST).getDamageValue() > 0
                                && Math.abs(guard.getAbsorptionAmount() - (10F - cost)) < .0001F,
                        "减半再算承担者护甲并扣确切吸收值；实际受护/承担 HP、护甲损耗、剩余吸收："
                                + target.getHealth() + "/" + guard.getHealth() + "/"
                                + guard.getItemBySlot(EquipmentSlot.CHEST).getDamageValue() + "/" + guard.getAbsorptionAmount());
                h.succeed();
            } finally {
                TownSaveData.get(level).remove(town.id().toString(), null);
            }
        });
    }

    @GameTest(template = ROOM)
    public static void nestedHurtCannotFakeTheTransferReceipt(GameTestHelper h) {
        var town = town(h);
        var level = h.getLevel();
        try {
            Resident target = spawn(h, 4, null, town.id());
            Resident guard = spawn(h, 5, TraitType.SELFLESS, town.id());
            var enemy = h.spawn(EntityType.ZOMBIE, new BlockPos(2, 1, 5));
            enemy.setNoAi(true);
            var source = level.damageSources().mobAttack(enemy);
            var nested = new java.util.concurrent.atomic.AtomicBoolean();
            Consumer<LivingIncomingDamageEvent> listen = e -> {
                if (e.getEntity() == guard && e.getSource() == source && nested.compareAndSet(false, true)) {
                    guard.hurt(source, 1F);
                    e.setCanceled(true);
                }
            };
            NeoForge.EVENT_BUS.addListener(LivingIncomingDamageEvent.class, listen);
            try { target.hurt(source, 4F); }
            finally { NeoForge.EVENT_BUS.unregister(listen); }
            h.assertTrue(nested.get() && guard.getHealth() == 19F && target.getHealth() == 16F,
                    "同一守护者和伤害源的嵌套命中，不可伪装成被取消的外层结算");
        } finally {
            TownSaveData.get(level).remove(town.id().toString(), null);
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void selflessPlayerScopeRequiresExplicitMembership(GameTestHelper h) {
        var town = town(h);
        var level = h.getLevel();
        try {
            Resident guard = spawn(h, 5, TraitType.SELFLESS, town.id());
            var player = new net.neoforged.neoforge.common.util.FakePlayer(level,
                    new com.mojang.authlib.GameProfile(UUID.randomUUID(), "selfless-fixture"));
            player.moveTo(h.absolutePos(new BlockPos(4, 1, 5)).getBottomCenter());
            var enemy = h.spawn(EntityType.ZOMBIE, new BlockPos(2, 1, 5));
            enemy.setNoAi(true);
            var source = level.damageSources().mobAttack(enemy);
            // 玩家只作边界夹具：直接测 armor 前截获，守护者真实走 hurt。
            var outside = new net.neoforged.neoforge.common.damagesource.DamageContainer(source, 8F);
            h.assertTrue(!SelflessGuard.intercept(player, outside) && guard.getHealth() == 20F,
                    "开放权限的空成员表不是正式城镇成员");
            town.addMember(player.getUUID(), "selfless-fixture");
            var inside = new net.neoforged.neoforge.common.damagesource.DamageContainer(source, 8F);
            h.assertTrue(SelflessGuard.intercept(player, inside) && inside.getNewDamage() == 0F
                    && guard.getHealth() == 16F, "实际位于镇域内的成员可受保护");
        } finally {
            TownSaveData.get(level).remove(town.id().toString(), null);
        }
        h.succeed();
    }

    private static void preferences(Resident resident, Map<String, Boolean> truth) {
        var root = new CompoundTag();
        var state = new CompoundTag();
        var data = new ListTag();
        truth.forEach((id, liked) -> {
            var row = new CompoundTag();
            row.putString("Id", id);
            row.putBoolean("Likes", liked);
            data.add(row);
        });
        state.putInt("Version", 1);
        state.put("Base", data);
        root.put("PreferenceState", state);
        resident.getPrefs().preferenceState().load(root, false);
        resident.syncClient();
    }

    @GameTest(template = ROOM)
    public static void duplicityUsesFixedDecoysAndOnlyRealWitnessReveals(GameTestHelper h) {
        var r = spawn(h, 4, TraitType.DUPLICITY, null);
        preferences(r, Map.of(RED, true, RAIN, false, APPLE, true));
        var original = r.getArchive().preferenceViews();
        String color = original.stream().filter(v -> v.category().equals("aesthetic")).findFirst().orElseThrow()
                .name().getString();
        h.assertTrue(!color.equals("红色") && original.stream().allMatch(PreferenceMasquerade::masked)
                && r.likesPreferenceAny(java.util.Set.of(RED)) && r.dislikesPreference(RAIN),
                "客户端隐藏，真实喜恶仍供原算法使用");
        String nbt = r.getArchive().save().toString();
        h.assertTrue(!nbt.contains(RED) && !nbt.contains(RAIN) && !nbt.contains(APPLE),
                "客户端封包不含真实稳定 ID");
        var persisted = r.saveWithoutId(new CompoundTag());
        r.load(persisted);
        r.syncClient();
        h.assertTrue(r.getArchive().preferenceViews().equals(original), "伪装及行身份重登一致");
        r.notePreference("bmfstown:color/minecraft/black");
        h.assertTrue(r.getArchive().preferenceViews().equals(original), "无论是否刚好等于假项，触发非真实对象不揭晓");
        r.notePreference(RED);
        h.assertTrue(r.getArchive().preferenceViews().stream().filter(v -> !PreferenceMasquerade.masked(v))
                .map(v -> v.id()).toList().equals(java.util.List.of(RED))
                && r.lifeEmote() != 0, "无需旁观，实际事件只揭晓该行并有视觉反馈");
        r.load(r.saveWithoutId(new CompoundTag()));
        r.syncClient();
        h.assertTrue(ResidentSnapshot.load(r.getArchive().save()).preferenceViews().stream()
                .anyMatch(v -> v.id().equals(RED) && !PreferenceMasquerade.masked(v)),
                "揭晓写入真实已序列化的客户端视图，重登保持");
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void duplicityCannotLikeAndDislikeSameWeatherDecoy(GameTestHelper h) {
        var r = spawn(h, 4, TraitType.DUPLICITY, null);
        String clear = "bmfstown:weather/bmfstown/clear";
        String thunder = "bmfstown:weather/bmfstown/thunder";
        String snow = "bmfstown:weather/bmfstown/snow";
        preferences(r, Map.of(RAIN, false, clear, true));
        var masks = r.getPersistentData().getCompound("bmfstown:preference_masks_v1");
        var slot = masks.getCompound(RAIN).getUUID("Slot");
        for (String key : java.util.List.of(RAIN, clear)) masks.getCompound(key).putString("Decoy", thunder);
        r.syncClient();
        var display = r.getArchive().preferenceViews();
        var weather = display.stream().filter(v -> "nature".equals(v.category())).toList();
        h.assertTrue(weather.size() == 2 && weather.stream().allMatch(PreferenceMasquerade::masked)
                && !weather.get(0).name().equals(weather.get(1).name())
                && slot.equals(masks.getCompound(RAIN).getUUID("Slot"))
                && r.dislikesPreference(RAIN) && r.likesPreferenceAny(java.util.Set.of(clear)),
                "既要修正旧档喜欢和讨厌同一假天气，也不能重置行身份或真实喜恶");
        r.load(r.saveWithoutId(new CompoundTag()));
        r.syncClient();
        h.assertTrue(display.equals(r.getArchive().preferenceViews()), "修正后重载不变");
        r.notePreference(thunder);
        h.assertTrue(display.equals(r.getArchive().preferenceViews()), "遇到假天气不揭晓");
        r.notePreference(RAIN);
        h.assertTrue(r.getArchive().preferenceViews().stream().filter(v -> !PreferenceMasquerade.masked(v))
                .map(v -> v.id()).toList().equals(java.util.List.of(RAIN)), "下雨只揭晓雨天这一项");
        var all = spawn(h, 6, TraitType.DUPLICITY, null);
        preferences(all, Map.of(RAIN, false, clear, true, thunder, false, snow, true));
        var hidden = all.getArchive().preferenceViews().stream().filter(v -> "nature".equals(v.category())).toList();
        h.assertTrue(hidden.size() == 4 && hidden.stream().allMatch(v -> PreferenceMasquerade.masked(v)
                && v.name().equals(net.minecraft.network.chat.Component.translatable(
                "gui.bmfstown.resident.preference.masked_unavailable"))), "无可用同类假项时隐藏真实偏好");
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void visiblePerkRequirementsMatchServer(GameTestHelper h) {
        Resident worker = spawn(h, 4, TraitType.FOOL_SAGE, null);
        worker.getIdentity().setProfession(ProfessionType.WORKER);
        var growth = worker.getGrowth();
        var nodes = Perks.nodesFor(ProfessionType.WORKER);
        var options = Perks.branchesFor(ProfessionType.WORKER);
        for (TraitType trait : new TraitType[]{TraitType.FOOL_SAGE, TraitType.WALRUS}) {
            worker.getTraitState().setTraitForCommand(trait);
            for (int n = 0; n < nodes.length; n++) {
                int required = Perks.requiredTier(trait, n);
                int expected = trait == TraitType.FOOL_SAGE ? 9 : new int[]{3, 6, 9}[n];
                h.assertTrue(required == expected, "特性应决定每个节点的实际门槛");
                int threshold = com.bmf.bmfstown.entity.profile.SkillTiers.floorXp(required);
                growth.setSkillXp(SkillType.CRAFTING, threshold - 1);
                h.assertTrue(!Perks.canChoose(worker.getIdentity(), growth, trait, nodes[n], options[n][0]),
                        "门槛前不可选");
                growth.setSkillXp(SkillType.CRAFTING, threshold);
                h.assertTrue(Perks.canChoose(worker.getIdentity(), growth, trait, nodes[n], options[n][0]),
                        "达到展示门槛后可以选");
            }
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void dylarReturningOnNextAmnesiaDayCannotRecoverEarly(GameTestHelper h) {
        var level = h.getLevel();
        long original = level.getDayTime();
        Resident r = spawn(h, 4, TraitType.DYLAR, null);
        long day = Math.max(7, TownCalendar.absoluteDay(level) + 1);
        long phaseDay = day + Math.floorMod(DylarMemory.phase(r) - day, 7);
        try {
            level.setDayTime(phaseDay * 24000L);
            DylarMemory.tick(level, r);
            var old = r.saveWithoutId(new CompoundTag());
            level.setDayTime((phaseDay + 7) * 24000L);
            r.load(old);
            DylarMemory.tick(level, r);
            h.assertTrue(DylarMemory.active(r) && r.getMood() == 40, "失忆天重载不能提前补前轮回复");
            level.setDayTime((phaseDay + 8) * 24000L);
            DylarMemory.tick(level, r);
            DylarMemory.tick(level, r);
            h.assertTrue(!DylarMemory.active(r) && r.getMood() == 50, "真正恢复只加一次 10，不补算两轮");
        } finally {
            level.setDayTime(original);
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void dylarMasksButNeverDestroysProgressAndRecoversOnlyOnce(GameTestHelper h) {
        var level = h.getLevel();
        long original = level.getDayTime();
        Resident r = spawn(h, 4, TraitType.DYLAR, null);
        var growth = r.getGrowth();
        r.getIdentity().setProfession(ProfessionType.WORKER);
        growth.setSkillXp(SkillType.CRAFTING, 60_000);
        growth.setPerkChoice(ProfessionType.WORKER, Perks.NODE_W_MASTER, "wiring");
        r.getMemoryState().addImpression("eat_favored", 1, 35, "minecraft:apple");
        r.getMemoryState().addProgress(MemoryState.TYPE_STARVING, 1, 100, 100);
        r.getMemoryState().remember("test:long-career", 1, "long-term");
        long day = Math.max(7, TownCalendar.absoluteDay(level) + 1);
        long activeDay = day + Math.floorMod(DylarMemory.phase(r) - day, 7);
        try {
            level.setDayTime(activeDay * 24000L);
            DylarMemory.tick(level, r);
            h.assertTrue(DylarMemory.isLossDay(r, activeDay)
                    && !Perks.canChoose(r.getIdentity(), growth, TraitType.DYLAR, Perks.NODE_W_MASTER, "mechanism"),
                    "失忆日经验已达标也不可改选");
            h.assertTrue(DylarMemory.active(r) && growth.skillXp(SkillType.CRAFTING) == 60_000
                    && growth.activeXp(SkillType.CRAFTING) == 0
                    && growth.perkChoice(ProfessionType.WORKER, Perks.NODE_W_MASTER) == null
                    && r.getArchive().perkChoice(ProfessionType.WORKER, Perks.NODE_W_MASTER) == null,
                    "不删除职业档、仍积攒本项但暂不提供经验加成和 Perk");
            h.assertTrue(!r.getMemoryState().hasFirmMemory(MemoryState.TYPE_STARVING)
                    && r.getMemoryState().impressions().isEmpty()
                    && r.getMemoryState().hasExperience("test:long-career"),
                    "暂不使用记忆，但当前与旧的个人记录仍持久");
            r.addSkillXp(SkillType.CRAFTING, 2);
            h.assertTrue(growth.skillXp(SkillType.CRAFTING) == 60_002, "失忆日真做事的基础进度不丢");
            r.load(r.saveWithoutId(new CompoundTag()));
            DylarMemory.tick(level, r);
            h.assertTrue(growth.activeXp(SkillType.CRAFTING) == 0 && r.getMood() == 40,
                    "失忆日重登不提前回复");
            level.setDayTime((activeDay + 1) * 24000L);
            DylarMemory.tick(level, r);
            h.assertTrue(!DylarMemory.isLossDay(r, activeDay + 1)
                    && Perks.canChoose(r.getIdentity(), growth, TraitType.DYLAR, Perks.NODE_W_MASTER, "mechanism"),
                    "次日天赋恢复可选");
            h.assertTrue(growth.activeXp(SkillType.CRAFTING) == 60_002
                    && "wiring".equals(growth.perkChoice(ProfessionType.WORKER, Perks.NODE_W_MASTER))
                    && r.getMemoryState().hasFirmMemory(MemoryState.TYPE_STARVING)
                    && !r.getMemoryState().impressions().isEmpty() && r.getMood() == 50,
                    "次日能力与记忆恢复，固定且只加 10");
            r.load(r.saveWithoutId(new CompoundTag()));
            level.setDayTime(activeDay * 24000L);
            DylarMemory.tick(level, r);
            level.setDayTime((activeDay + 1) * 24000L);
            DylarMemory.tick(level, r);
            h.assertTrue(r.getMood() == 50, "回拨、重登和重复跨日不能反复回复心情");
        } finally {
            level.setDayTime(original);
        }
        h.succeed();
    }
}
