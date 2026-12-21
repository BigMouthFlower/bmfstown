package com.bmf.bmfstown.gametest;

import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.chronicle.Friendships;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.leisure.FamiliarFaces;
import com.bmf.bmfstown.smith.SmithEquipmentEvents;
import com.bmf.bmfstown.smith.SmithGear;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameType;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

@GameTestHolder("bmfstown")
@PrefixGameTestTemplate(false)
public final class BookStoneExtraTests {
    private static final String ROOM = "fireworkstests.room13x6x11";

    @GameTest(template = ROOM)
    public static void chainUsesActualEquipmentSlots(GameTestHelper h) {
        var actor = h.spawn(EntityType.ZOMBIE, new BlockPos(2, 1, 2));
        var host = new ItemStack[] {new ItemStack(Items.NETHERITE_HELMET), new ItemStack(Items.NETHERITE_CHESTPLATE),
                new ItemStack(Items.NETHERITE_LEGGINGS), new ItemStack(Items.NETHERITE_BOOTS)};
        var lining = new ItemStack[] {new ItemStack(Items.CHAINMAIL_HELMET), new ItemStack(Items.CHAINMAIL_CHESTPLATE),
                new ItemStack(Items.CHAINMAIL_LEGGINGS), new ItemStack(Items.CHAINMAIL_BOOTS)};
        var slots = new EquipmentSlot[] {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
        double sum = 0;
        for (int i = 0; i < slots.length; i++) {
            h.assertTrue(SmithGear.install(host[i], "chain", lining[i], h.getLevel().registryAccess()), "attach lining");
            sum += SmithEquipmentEvents.chainArmor(host[i], slots[i]);
            actor.setItemSlot(slots[i], host[i]);
        }
        h.assertTrue(sum == 3 && SmithEquipmentEvents.chainArmor(host[0], EquipmentSlot.CHEST) == 0, "3 armor points, only equipped slots");
        h.runAfterDelay(3, () -> {
            h.assertTrue(actor.getAttributeValue(Attributes.ARMOR) >= 23, "the actual armor attribute includes the lining");
            actor.setItemSlot(EquipmentSlot.FEET, ItemStack.EMPTY);
            h.runAfterDelay(3, () -> {
                h.assertTrue(actor.getAttributeValue(Attributes.ARMOR) < 23, "taking boots off removes their contribution");
                h.succeed();
            });
        });
    }

    @GameTest(template = ROOM)
    public static void sweepPreservesPrimaryAndOrdinaryCollateral(GameTestHelper h) {
        sweep(h, false);
    }

    @GameTest(template = ROOM)
    public static void sweepingEdgePreservesFriendlyHealthAndMomentum(GameTestHelper h) {
        sweep(h, true);
    }

    private static void sweep(GameTestHelper h, boolean enchanted) {
        var player = h.makeMockPlayer(GameType.SURVIVAL);
        var p = h.absolutePos(new BlockPos(3, 1, 3)).getCenter();
        player.setPos(p.x, p.y - 0.5, p.z);
        var sword = new ItemStack(Items.IRON_SWORD);
        if (enchanted) sword.enchant(h.getLevel().registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
                .getOrThrow(Enchantments.SWEEPING_EDGE), 3);
        player.setItemInHand(InteractionHand.MAIN_HAND, sword);
        var main = h.spawn(EntityType.HUSK, new BlockPos(4, 1, 3));
        var other = h.spawn(EntityType.HUSK, new BlockPos(4, 1, 4));
        var friend = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(4, 1, 2));
        var warrior = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(5, 1, 3));
        main.setNoAi(true); other.setNoAi(true); friend.setNoAi(true); warrior.setNoAi(true);
        warrior.changeProfession(ProfessionType.WARRIOR);
        h.runAfterDelay(5, () -> {
            // Mock player is not in playerList and does not tick normally.
            for (int i = 0; i < 30; i++) player.tick();
            player.setPos(p.x, p.y - 0.5, p.z);
            player.setOnGround(true);
            float hp = friend.getHealth(), guardHp = warrior.getHealth(), secondary = other.getHealth(), direct = main.getHealth();
            var movement = friend.getDeltaMovement();
            player.attack(main);
            h.assertTrue(main.getHealth() < direct && other.getHealth() < secondary, "actual sword and vanilla sweep both hit");
            h.assertTrue(friend.getHealth() == hp && warrior.getHealth() == guardHp
                    && friend.getDeltaMovement().equals(movement) && friend.getLastHurtByMob() != player,
                    "protected civilians and guards before any sweep side effects");
            player.attack(friend);
            h.assertTrue(friend.getHealth() < hp, "direct attacks still work");
            h.succeed();
        });
    }

    private static long receipts(Resident r,String kind) {
        return r.getStatus().thoughts().stream().filter(t -> t.key().endsWith(kind)).count();
    }

    @GameTest(template = ROOM, timeoutTicks = 235)
    public static void sharedFightChoosesOneActualPairNotAllWitnesses(GameTestHelper h) {
        var l=h.getLevel();var town=UUID.randomUUID();
        var v1=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(2,1,2));
        var v2=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(3,1,3));
        var strong=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(2,1,3));
        var weak=h.spawn(ModEntities.RESIDENT.get(),new BlockPos(3,1,2));
        for (var r:new Resident[]{v1,v2,strong,weak}) {
            r.setNoAi(true); r.getIdentity().setTownId(town);
            r.getStatus().ensureGenerated(r,l);
            r.getStatus().setAxis(com.bmf.bmfstown.entity.profile.PersonalityAxis.HOPE,50);
        }
        strong.changeProfession(ProfessionType.WARRIOR); weak.changeProfession(ProfessionType.WARRIOR);
        var a=h.spawn(EntityType.HUSK,new BlockPos(4,1,2));
        var b=h.spawn(EntityType.HUSK,new BlockPos(4,1,3));
        a.setNoAi(true);b.setNoAi(true);a.setTarget(v1);b.setTarget(v2);
        h.assertTrue(a.doHurtTarget(v1) && b.doHurtTarget(v2),"two ongoing threats");
        h.assertTrue(a.hurt(l.damageSources().mobAttack(strong),8) && b.hurt(l.damageSources().mobAttack(strong),2),
                "one protector links the two targets in the same encounter");
        h.runAfterDelay(16,() -> {
            h.assertTrue(a.hurt(l.damageSources().mobAttack(weak),1),"another actually assisted, but less");
            a.hurt(l.damageSources().genericKill(),1000);b.hurt(l.damageSources().genericKill(),1000);
        });
        h.runAfterDelay(185,() -> {
            h.assertTrue(receipts(strong,"combat_rescue_helped")==1 && receipts(v1,"combat_rescue_thanks")==1
                    && receipts(weak,"combat_rescue_helped")==0 && receipts(v2,"combat_rescue_thanks")==0,
                    "a multi-enemy, multi-victim, multi-helper encounter settles only its strongest real pair");
            h.assertTrue(FamiliarFaces.rank(l,v1,weak)==0 && FamiliarFaces.rank(l,v2,strong)==0,
                    "others do not gain ordinary rescue familiarity");
            h.succeed();
        });
    }

    @GameTest(template = ROOM, timeoutTicks = 220, batch = "zzz_rescueLedger")
    public static void rescueNeedsRealHelpAndSettlesOnlyFamiliarity(GameTestHelper h) {
        var level = h.getLevel();
        var faces = FamiliarFaces.get(level);
        long originalClock = level.getDayTime();
        long day = Math.max(com.bmf.bmfstown.calendar.TownCalendar.absoluteDay(level),
                faces.save(new net.minecraft.nbt.CompoundTag(), level.registryAccess()).getLong("Day"));
        level.setDayTime(day * 24000L + 6000);
        var town = UUID.randomUUID();
        Resident civilian = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(2, 1, 2));
        Resident warrior = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(3, 1, 2));
        Resident witness = h.spawn(ModEntities.RESIDENT.get(), new BlockPos(2, 1, 3));
        for (Resident resident : new Resident[] {civilian, warrior, witness}) {
            resident.setNoAi(true);
            resident.getIdentity().setTownId(town);
        }
        civilian.setCustomName(net.minecraft.network.chat.Component.literal("Hearth208"));
        warrior.setCustomName(net.minecraft.network.chat.Component.literal("Guard208"));
        warrior.changeProfession(ProfessionType.WARRIOR);
        var zombie = h.spawn(EntityType.HUSK, new BlockPos(3, 1, 3));
        zombie.setNoAi(true);
        zombie.setTarget(civilian);
        h.assertTrue(zombie.getTarget() == civilian, "actual threat acquisition");
        h.assertTrue(zombie.doHurtTarget(civilian), "threat hits resident");
        h.assertTrue(zombie.hurt(level.damageSources().mobAttack(warrior), 3), "warrior successfully damages the attacker");
        h.assertTrue(zombie.isAlive() && FamiliarFaces.rank(h.getLevel(), civilian, warrior) == 0,
                "effective help is not an instant rescue");
        h.runAfterDelay(20, () -> {
            zombie.hurt(level.damageSources().genericKill(), 1000);
            h.assertFalse(zombie.isAlive(), "attack independently ends without the helper getting the last hit");
        });
        h.runAfterDelay(170, () -> {
            var bonds = Friendships.get(h.getLevel());
            int credited = faces.recentDays(Friendships.Pair.of(Friendships.socialId(civilian),
                    Friendships.socialId(warrior)), town, day);
            level.setDayTime(originalClock);
            h.assertTrue(credited == 1, "a helper without the last hit is recognized");
            h.assertTrue(warrior.getStatus().thoughts().stream().filter(t -> t.key().endsWith("combat_rescue_helped")
                    && t.arg()!=null && t.arg().contains("Hearth208")).count()==1,"actual warrior remembers beneficiary once");
            h.assertTrue(civilian.getStatus().thoughts().stream().filter(t -> t.key().endsWith("combat_rescue_thanks")
                    && t.arg()!=null && t.arg().contains("Guard208")).count()==1,"beneficiary remembers actual rescuer even with blank dialogue");
            h.assertTrue(witness.getStatus().thoughts().stream().noneMatch(t->t.key().contains("combat_rescue")),"observer gets no rescue mood or thought");
            h.assertTrue(FamiliarFaces.rank(h.getLevel(), civilian, witness) == 0, "bystander gets no credit");
            h.assertTrue(bonds.bond(Friendships.socialId(civilian), Friendships.socialId(warrior)) == null,
                    "ordinary rescue does not create friendship");
            h.succeed();
        });
    }
}
