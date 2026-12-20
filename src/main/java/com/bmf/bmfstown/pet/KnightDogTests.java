package com.bmf.bmfstown.pet;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.TraitType;
import com.bmf.bmfstown.mount.MountGoal;
import com.bmf.bmfstown.mixin.LivingChargeAccessor;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class KnightDogTests {
    private static Resident owner(GameTestHelper h) {
        for (int x=1; x<=11; ++x) for (int z=1; z<=8; ++z) h.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
        Resident owner = CompanionTests.resident(h, 3, "wolf", false);
        owner.getTraitState().setTraitForCommand(TraitType.DOG_RIDER);
        KnightDogs.ensure(owner, h.getLevel());
        return owner;
    }

    @GameTest(template = CompanionTests.ROOM)
    public static void onlyReadyMilitaryRepairLetsPeacefulRiderDismount(GameTestHelper h) {
        var l=h.getLevel();var rider=owner(h);var dog=KnightDogs.mount(rider);var id=java.util.UUID.randomUUID();
        var town=new com.bmf.bmfstown.town.Town(id,"Repair rider","test",l.dimension().location().toString(),h.absolutePos(new BlockPos(0,0,0)),h.absolutePos(new BlockPos(12,5,10)));
        com.bmf.bmfstown.town.TownSaveData.get(l).add(town);rider.getIdentity().setTownId(id);rider.getIdentity().setProfession(com.bmf.bmfstown.entity.profile.ProfessionType.WARRIOR);rider.syncClient();
        var smith=h.spawn(com.bmf.bmfstown.ModEntities.RESIDENT.get(),new BlockPos(6,1,4));smith.setNoAi(true);smith.getIdentity().setTownId(id);smith.getIdentity().setProfession(com.bmf.bmfstown.entity.profile.ProfessionType.BLACKSMITH);smith.syncClient();
        var anvil=new BlockPos(5,1,4);h.setBlock(anvil,Blocks.ANVIL);h.setBlock(anvil.south(),Blocks.CHEST);
        var pos=h.absolutePos(anvil.south());town.workshop().containers.add(pos.asLong());
        var chest=(net.minecraft.world.level.block.entity.ChestBlockEntity)l.getBlockEntity(pos);
        var armor=new ItemStack(Items.IRON_CHESTPLATE);armor.setDamageValue(180);rider.setItemSlot(EquipmentSlot.CHEST,armor);
        com.bmf.bmfstown.town.ArmoryOrders.get(l).setRepair(id,rider.getUUID(),true);
        h.assertTrue(rider.startRiding(dog),"real bonded wolf must accept rider");
        rider.tickCount=Math.floorMod(-rider.getId(),com.bmf.bmfstown.entity.EquipmentRepairRules.SCAN_INTERVAL_TICKS);
        h.assertTrue(!com.bmf.bmfstown.entity.EquipmentRepairGoal.reserveBeforeDismount(rider)&&rider.getVehicle()==dog,"no stock must not disturb cavalry");
        chest.setItem(0,new ItemStack(Items.IRON_INGOT,4));chest.setChanged();
        rider.setWorkMode(com.bmf.bmfstown.entity.WorkMode.FOLLOW,java.util.UUID.randomUUID(),null);
        h.assertTrue(!com.bmf.bmfstown.entity.EquipmentRepairGoal.reserveBeforeDismount(rider)&&rider.isPassenger(),"follow must not dismount");
        rider.setWorkMode(com.bmf.bmfstown.entity.WorkMode.NONE,null,null);rider.setTarget(smith);
        h.assertTrue(!com.bmf.bmfstown.entity.EquipmentRepairGoal.reserveBeforeDismount(rider)&&rider.isPassenger(),"combat must not dismount");
        rider.setTarget(null);
        h.assertTrue(com.bmf.bmfstown.entity.EquipmentRepairGoal.reserveBeforeDismount(rider)&&!rider.isPassenger(),"stocked peaceful order should secure appointment and dismount");
        var reserved=com.bmf.bmfstown.entity.EquipmentRepairCoordinator.byCustomer(l,rider.getUUID());
        h.assertTrue(reserved!=null && reserved.hasBlacksmith(smith.getUUID()) && KnightDogs.mount(rider)==dog && chest.getItem(0).getCount()==4 && armor.getDamageValue()==180,"bond and property unchanged until real work");
        com.bmf.bmfstown.entity.EquipmentRepairCoordinator.release(l,reserved);h.succeed();
    }

    @GameTest(template = CompanionTests.ROOM)
    public static void companionApproachesWithinBoardingDistance(GameTestHelper h) {
        var r = owner(h);
        var dog = KnightDogs.mount(r);
        dog.moveTo(r.getX() + 3, r.getY(), r.getZ());
        var follow = dog.goalSelector.getAvailableGoals().stream().map(w -> w.getGoal())
                .filter(g -> g instanceof CompanionGoal).findFirst().orElseThrow();
        h.assertTrue(follow.canUse(), "专属狗停在原伴宠 5 格内，无法主动进入主人 2 格登骑范围");
        h.succeed();
    }

    @GameTest(template = CompanionTests.ROOM)
    public static void blockedChargeCannotSpendOldRunUp(GameTestHelper h) {
        var r = owner(h);
        var dog = KnightDogs.mount(r);
        var target = h.spawn(EntityType.COW, new BlockPos(9, 1, 4));
        r.setTarget(target);
        h.assertTrue(r.startRiding(dog), "骑手未上狗");
        var attack = new MountGoal(r);
        attack.tickMounted();
        dog.setPos(target.position().add(-2.2, 0, 0));
        r.setPos(dog.position().add(0, .6, 0));
        var wall = target.blockPosition().west();
        for (int y = 0; y < 4; y++) h.getLevel().setBlockAndUpdate(wall.above(y), Blocks.STONE.defaultBlockState());
        h.assertTrue(!r.hasLineOfSight(target), "反例未阻断视线");
        attack.tickMounted();
        for (int y = 0; y < 4; y++) h.getLevel().setBlockAndUpdate(wall.above(y), Blocks.AIR.defaultBlockState());
        dog.setPos(target.position().add(-1, 0, 0));
        r.setPos(dog.position().add(0, .6, 0));
        float before = target.getHealth();
        h.assertTrue(r.hasLineOfSight(target) && attack.strike(target, () -> true)
                && target.getHealth() == before, "丢失视线后沿用旧冲锋，多结算一次咬击");
        h.succeed();
    }

    @GameTest(template = CompanionTests.ROOM, timeoutTicks = 270)
    public static void knightReturnsOnce(GameTestHelper h) {
        var r = owner(h);
        var wolf = KnightDogs.mount(r);
        var level = h.getLevel();
        h.assertTrue(wolf != null && wolf.hasCustomName() && Companions.hasPet(r), "专属狗缺失");
        wolf.setCustomName(Component.literal("白尾"));
        var id = wolf.getUUID();
        var variant = wolf.getVariant();
        KnightDogs.ensure(r, level);
        h.assertTrue(id.equals(KnightDogs.mount(r).getUUID()), "重复生成");
        wolf.hurt(level.damageSources().generic(), 500);
        var data = CompanionData.get(level);
        var copy = CompanionData.load(data.save(new CompoundTag(), level.registryAccess()), level.registryAccess());
        h.assertTrue(copy.knightDogs.get(id).due() == level.getGameTime() + 200 && copy.pending(r.getUUID()) == null
                && id.equals(copy.petOf(r.getUUID())), "未保留身份或产生普通丧宠");
        h.runAfterDelay(190, () -> h.assertTrue(KnightDogs.mount(r) == null && Companions.hasPet(r), "提前复活或释放名额"));
        h.runAfterDelay(225, () -> {
            var returned = KnightDogs.mount(r);
            h.assertTrue(returned != null && returned.isAlive() && returned.getUUID().equals(id)
                    && returned.getVariant().equals(variant) && returned.getName().getString().equals("白尾"), "外观/身份丢失");
            returned.hurt(level.damageSources().generic(), 500);
            r.hurt(level.damageSources().generic(), 500);
            h.assertTrue(!data.knightDogs.containsKey(id) && data.petOf(r.getUUID()) == null, "丧主后仍在等待复活");
            h.succeed();
        });
    }

    @GameTest(template = CompanionTests.ROOM)
    public static void unloadedAndLegacyPets(GameTestHelper h) {
        var level = h.getLevel();
        var r = owner(h);
        var dog = KnightDogs.mount(r);
        var data = CompanionData.get(level);
        dog.discard();
        KnightDogs.ensure(r, level);
        h.assertTrue(KnightDogs.mount(r) == null && !data.knightDogs.get(dog.getUUID()).waiting(), "卸载不能补生");
        var legacy = CompanionTests.resident(h, 8, "cat", true);
        var cat = h.spawn(EntityType.CAT, new BlockPos(9,1,4));
        h.assertTrue(Companions.adopt(legacy, cat), "旧档准备");
        legacy.getTraitState().setTraitForCommand(TraitType.DOG_RIDER);
        KnightDogs.ensure(legacy, level);
        h.assertTrue(KnightDogs.mount(legacy) == null && data.petOf(legacy.getUUID()).equals(cat.getUUID()), "抢占旧宠");
        h.succeed();
    }

    @GameTest(template = CompanionTests.ROOM)
    public static void jointStrikeWhileMounted(GameTestHelper h) {
        var rider = owner(h);
        var dog = KnightDogs.mount(rider);
        var target = h.spawn(EntityType.COW, new BlockPos(9,1,4));
        target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(100);
        target.setHealth(100);
        target.setNoAi(true);
        rider.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
        rider.setTarget(target);
        h.assertTrue(rider.startRiding(dog), "非战士在真实还击时可骑乘");
        var attack = new MountGoal(rider);
        attack.tickMounted();
        dog.setPos(target.position().add(-1, 0, 0));
        rider.setPos(dog.position().add(0, .6, 0));
        final int[] calls = {0};
        float[] loss = {0};
        boolean hit = attack.strike(target, () -> {
            calls[0]++;
            boolean accepted = rider.doHurtTarget(target);
            loss[0] = 100 - target.getHealth();
            return accepted;
        });
        double bite = dog.getAttributeValue(Attributes.ATTACK_DAMAGE);
        h.assertTrue(hit && loss[0] > 0 && Math.abs(100 - target.getHealth() - loss[0] - bite) < .01
                && target.invulnerableTime > 0, "第二次伤害被受伤保护吞掉，或失去保护");
        h.assertTrue(!attack.strike(target, () -> { calls[0]++; return true; }) && calls[0] == 1, "同一冲撞重复攻击");
        h.succeed();
    }

    @GameTest(template = CompanionTests.ROOM)
    public static void differentialChargeKeepsVictimGuard(GameTestHelper h) {
        var rider = owner(h);
        var dog = KnightDogs.mount(rider);
        var target = h.spawn(EntityType.COW, new BlockPos(9, 1, 4));
        target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(100);
        target.setHealth(100);
        target.setNoAi(true);
        rider.setTarget(target);
        h.assertTrue(rider.startRiding(dog), "未能骑上专属狗");
        var attack = new MountGoal(rider);
        attack.tickMounted();
        dog.setPos(target.position().add(-1, 0, 0));
        rider.setPos(dog.position().add(0, .6, 0));
        var src = h.getLevel().damageSources();
        h.assertTrue(target.hurt(src.generic(), 1), "前一次伤害未成立");
        target.invulnerableTime = 15;
        float before = target.getHealth();
        h.assertTrue(attack.strike(target, () -> target.hurt(src.mobAttack(rider), 8)), "骑手未命中");
        double bite = dog.getAttributeValue(Attributes.ATTACK_DAMAGE);
        h.assertTrue(Math.abs(before - target.getHealth() - 7 - bite) < .01, "旧无敌帧吞了配对咬击");
        h.assertTrue(target.invulnerableTime == 15 && ((LivingChargeAccessor)target).bmfstown$guardDamage() == 8
                        && !target.hurt(src.generic(), 7), "冲撞污染无关攻击的保护期或阈值");
        h.succeed();
    }
}
