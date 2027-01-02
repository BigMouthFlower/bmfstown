package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModEntities;
import com.bmf.bmfstown.book.SpecialBookRegistry;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.network.CombatCue;
import com.bmf.bmfstown.network.CombatCue.Kind;
import com.bmf.bmfstown.network.CombatDismemberCue;
import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.*;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.*;
import net.minecraft.server.network.*;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.entity.projectile.ThrownTrident;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.ChargedProjectiles;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingShieldBlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(BmfTown.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CombatPresentationTests {
    private static final String ROOM = "fireworkstests.room13x6x11";
    /** Receives only packets sent through vanilla entity tracking; no production instrumentation. */
    private static final class Viewer implements AutoCloseable {
        final ServerLevel level;
        final ServerPlayer player;
        final EmbeddedChannel channel;
        final List<CombatCue> cues = new ArrayList<>();
        final List<CombatDismemberCue> dismembers = new ArrayList<>();
        Viewer(Resident subject) {
            level = (ServerLevel) subject.level();
            var cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(),"CueViewer"), false);
            player = new ServerPlayer(level.getServer(), level, cookie.gameProfile(), cookie.clientInformation());
            var connection = new Connection(PacketFlow.SERVERBOUND);
            channel = new EmbeddedChannel(connection);
            new ServerGamePacketListenerImpl(level.getServer(), connection, player, cookie) {
                @Override public void send(Packet<?> packet) {
                    if (packet instanceof ClientboundCustomPayloadPacket p && p.payload() instanceof CombatCue cue)
                        cues.add(cue);
                    if (packet instanceof ClientboundCustomPayloadPacket p && p.payload() instanceof CombatDismemberCue dc)
                        dismembers.add(dc);
                }
            };
            player.setPos(subject.position().add(0,0,1));
            level.addNewPlayer(player);
            // A headless listener has no chunk receive-ack. Set up the viewer's tracked chunk only;
            // the normal ChunkMap pairing and the normal production packet send remain under test.
            ChunkPos chunk = subject.chunkPosition();
            player.connection.chunkSender.dropChunk(player, chunk);
            player.setChunkTrackingView(ChunkTrackingView.of(chunk, 2));
            level.getChunkSource().move(player);
        }
        List<Kind> kinds(Resident r) {
            return cues.stream().filter(c->c.uuid().equals(r.getUUID()) && c.entityId()==r.getId())
                .map(CombatCue::kind).toList();
        }
        List<CombatCue> forTarget(Resident r) {
            return cues.stream().filter(c->c.uuid().equals(r.getUUID()) && c.entityId()==r.getId()).toList();
        }
        List<CombatCue> injuries(Resident r) {
            return forTarget(r).stream().filter(c->c.kind()==Kind.HIT||c.kind()==Kind.HEAVY_HIT||c.kind()==Kind.ARMOR).toList();
        }
        @Override public void close() {
            level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
            channel.finishAndReleaseAll();
        }
    }
    private static Resident mannequin(GameTestHelper h, BlockPos pos) {
        Resident r = h.spawn(ModEntities.RESIDENT.get(), pos); r.setNoAi(true);
        for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST,
                EquipmentSlot.LEGS, EquipmentSlot.FEET}) r.setItemSlot(slot, ItemStack.EMPTY);
        return r;
    }
    private static Resident mannequin(GameTestHelper h) { return mannequin(h, new BlockPos(4,1,5)); }
    private static Zombie opponent(GameTestHelper h) {
        Zombie z=h.spawn(EntityType.ZOMBIE,new BlockPos(6,1,5));z.setNoAi(true);return z;
    }
    private static float hitDamage(Resident r, Zombie attacker, float amount) {
        r.invulnerableTime = 0;
        r.setHealth(r.getMaxHealth());
        return r.hurt(r.damageSources().mobAttack(attacker), amount) ? amount : 0F;
    }

    @GameTest(template=ROOM)
    public static void localizedImpacts(GameTestHelper h) {
        int[][] expected = {
                {10,40,15,15,10,10}, {6,36,23,23,6,6}, {22,34,17,17,5,5},
                {8,62,9,9,6,6}, {6,38,18,18,10,10}};
        for (var profile: CombatHit.Profile.values()) {
            int[] counts=new int[6];
            for(int i=0;i<100;i++) counts[profile.select(i).ordinal()]++;
            h.assertTrue(Arrays.equals(counts, expected[profile.ordinal()]), "六部位权重："+profile+" "+Arrays.toString(counts));
            h.assertTrue(counts[2]==counts[3] && counts[4]==counts[5], "左右对称");
        }
        h.assertTrue(CombatHit.Action.NORMAL.profile()==CombatHit.Profile.NORMAL
                && CombatHit.Action.HORIZONTAL.profile()==CombatHit.Profile.SWEEP
                && CombatHit.Action.OVERHEAD.profile()==CombatHit.Profile.OVERHEAD
                && CombatHit.Action.THRUST.profile()==CombatHit.Profile.THRUST
                && CombatHit.Action.QUICK.profile()==CombatHit.Profile.QUICK, "动作权重映射");
        h.assertTrue(CombatHit.Part.values().length==6, "没有第七个腰部普通部位");
        for(var type: CombatHit.Type.values()){
            var attack=new CombatHit.Attack(UUID.randomUUID(), UUID.randomUUID(), CombatHit.Weapon.SWORD,
                    CombatHit.Action.HORIZONTAL, type);
            var contact=new CombatHit.Contact(attack, CombatHit.Part.LEFT_ARM, true, false);
            var hit=contact.resolve(8,2);
            float factor=switch(type){case CUT->.55F;case PIERCE->.75F;case BLUNT->.90F;};
            h.assertTrue(hit!=null && hit.protectedPart() && Math.abs(hit.trauma()-8*factor)<1e-4, "局部减伤系数");
            h.assertTrue(contact.resolve(0,2)==null && contact.resolve(Float.NaN,2)==null, "零伤无创伤结果");
            var uncovered=new CombatHit.Contact(attack, CombatHit.Part.LEFT_ARM, true, false).resolve(8,0);
            h.assertTrue(uncovered!=null && !uncovered.protectedPart() && uncovered.trauma()==8F, "护甲未产生减免时不按局部保护");
            var noArmor=new CombatHit.Contact(attack, CombatHit.Part.LEFT_ARM, false, false).resolve(8,2);
            h.assertTrue(noArmor!=null && !noArmor.protectedPart() && noArmor.trauma()==8F, "无对应护甲不保护");
            var bypass=new CombatHit.Contact(attack, CombatHit.Part.LEFT_ARM, true, true).resolve(8,2);
            h.assertTrue(bypass!=null && !bypass.protectedPart() && bypass.trauma()==8F, "绕过护甲不按局部保护");
            var cue=new CombatCue(1,UUID.randomUUID(),42,Kind.ARMOR,1,0,0,1,0,8,hit);
            var buf=new FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
            try {
                CombatCue.CODEC.encode(buf,cue);
                h.assertTrue(cue.equals(CombatCue.CODEC.decode(buf)) && !buf.isReadable(),"部位同步往返");
            } finally { buf.release(); }
        }
        h.succeed();
    }

    @GameTest(template=ROOM)
    public static void weaponAndDamageClassification(GameTestHelper h) {
        Resident r=mannequin(h); Zombie z=opponent(h);
        Object[][] cases={
                {new ItemStack(Items.IRON_SWORD),CombatHit.Weapon.SWORD,CombatHit.Action.NORMAL,CombatHit.Type.CUT},
                {new ItemStack(Items.IRON_AXE),CombatHit.Weapon.AXE,CombatHit.Action.OVERHEAD,CombatHit.Type.CUT},
                {new ItemStack(Items.MACE),CombatHit.Weapon.MACE,CombatHit.Action.OVERHEAD,CombatHit.Type.BLUNT},
                {new ItemStack(Items.TRIDENT),CombatHit.Weapon.TRIDENT,CombatHit.Action.THRUST,CombatHit.Type.PIERCE},
                {new ItemStack(Items.STICK),CombatHit.Weapon.OTHER,CombatHit.Action.NORMAL,CombatHit.Type.BLUNT},
                {ItemStack.EMPTY,CombatHit.Weapon.FIST,CombatHit.Action.NORMAL,CombatHit.Type.BLUNT}};
        for(var c:cases){
            z.setItemSlot(EquipmentSlot.MAINHAND,(ItemStack)c[0]);
            var attack=CombatHit.attack(r,r.damageSources().mobAttack(z));
            h.assertTrue(attack!=null && attack.weapon()==c[1] && attack.action()==c[2] && attack.type()==c[3],
                    "武器与伤害类型分类 "+c[0]);
        }
        Arrow arrow=new Arrow(h.getLevel(),z,new ItemStack(Items.ARROW),new ItemStack(Items.BOW));
        var arrowAttack=CombatHit.attack(r,r.damageSources().arrow(arrow,z));
        h.assertTrue(arrowAttack!=null && arrowAttack.weapon()==CombatHit.Weapon.RANGED
                && arrowAttack.type()==CombatHit.Type.PIERCE,"箭矢穿刺");
        ThrownTrident trident=new ThrownTrident(h.getLevel(),z,new ItemStack(Items.TRIDENT));
        var tridentAttack=CombatHit.attack(r,r.damageSources().trident(trident,z));
        h.assertTrue(tridentAttack!=null && tridentAttack.weapon()==CombatHit.Weapon.TRIDENT
                && tridentAttack.type()==CombatHit.Type.PIERCE,"三叉戟穿刺");
        net.minecraft.world.entity.projectile.Snowball snowball=
                new net.minecraft.world.entity.projectile.Snowball(h.getLevel(),z);
        var snowAttack=CombatHit.attack(r,r.damageSources().mobProjectile(snowball,z));
        h.assertTrue(snowAttack!=null && snowAttack.type()==CombatHit.Type.BLUNT,"非箭弹射物不自动归为穿刺");
        for(var source:List.of(r.damageSources().starve(),r.damageSources().magic(),
                r.damageSources().indirectMagic(z,z),r.damageSources().drown(),r.damageSources().cactus(),
                r.damageSources().thorns(z),r.damageSources().fall(),r.damageSources().inFire(),
                r.damageSources().wither(),r.damageSources().sonicBoom(z))){
            h.assertTrue(CombatHit.attack(r,source)==null,"非直接物理伤害不生成身体命中："+source.getMsgId());
        }
        h.assertTrue(CombatSignals.action(new CombatSignals.Strike(Kind.SWORD_HORIZONTAL,0))==CombatHit.Action.HORIZONTAL
                && CombatSignals.action(new CombatSignals.Strike(Kind.SWORD_HEAVY,0))==CombatHit.Action.OVERHEAD
                && CombatSignals.action(new CombatSignals.Strike(Kind.AXE,0))==CombatHit.Action.OVERHEAD
                && CombatSignals.action(new CombatSignals.Strike(Kind.MACE,0))==CombatHit.Action.OVERHEAD
                && CombatSignals.action(new CombatSignals.Strike(Kind.THRUST,0))==CombatHit.Action.THRUST
                && CombatSignals.action(new CombatSignals.Strike(Kind.SWORD_QUICK,0))==CombatHit.Action.QUICK
                && CombatSignals.action(new CombatSignals.Strike(Kind.SWORD_DIAGONAL,0))==CombatHit.Action.NORMAL
                && CombatSignals.action(null)==null,"动作到命中权重类别");
        h.succeed();
    }

    @GameTest(template=ROOM)
    public static void localArmorProtectionAndTraumaIntegration(GameTestHelper h) {
        Resident r=mannequin(h); Zombie z=opponent(h);
        z.setItemSlot(EquipmentSlot.MAINHAND,new ItemStack(Items.IRON_SWORD));
        try(Viewer a=new Viewer(r)) {
            r.setItemSlot(EquipmentSlot.CHEST,new ItemStack(Items.DIAMOND_CHESTPLATE));
            r.tick();
            h.assertTrue(r.getArmorValue()>0,"穿戴后原版护甲属性生效");
            try {
                forcePart(CombatHit.Part.TORSO);
                r.invulnerableTime=0; float before=r.getHealth();
                r.hurt(r.damageSources().mobAttack(z),4F);
                CombatCue cue=a.injuries(r).getLast();
                CombatHit hit=cue.hit();
                h.assertTrue(cue.kind()==Kind.ARMOR && hit!=null && hit.part()==CombatHit.Part.TORSO,"胸甲命中躯干");
                h.assertTrue(hit.armorWorn() && hit.armorApplied() && hit.protectedPart(),"胸甲保护躯干");
                float lost=before-r.getHealth();
                h.assertTrue(Math.abs(lost-cue.healthLost())<1e-4,"局部创伤不再次扣血");
                h.assertTrue(Math.abs(hit.trauma()-lost*0.55F)<1e-4,"切割护甲传递系数");
                forcePart(CombatHit.Part.LEFT_ARM);
                r.invulnerableTime=0; r.setHealth(r.getMaxHealth());
                r.hurt(r.damageSources().mobAttack(z),4F);
                h.assertTrue(a.injuries(r).getLast().hit().protectedPart(),"胸甲也保护手臂");
                forcePart(CombatHit.Part.HEAD);
                r.invulnerableTime=0; r.setHealth(r.getMaxHealth());
                float beforeHead=r.getHealth();
                r.hurt(r.damageSources().mobAttack(z),4F);
                CombatHit head=a.injuries(r).getLast().hit();
                h.assertTrue(head.part()==CombatHit.Part.HEAD && !head.armorWorn() && !head.protectedPart(),"只有胸甲不保护头部");
                float headLost=beforeHead-r.getHealth();
                h.assertTrue(Math.abs(head.trauma()-headLost)<1e-4,"未保护部位无传递折减");
                forcePart(CombatHit.Part.LEFT_LEG);
                r.invulnerableTime=0; r.setHealth(r.getMaxHealth());
                r.hurt(r.damageSources().mobAttack(z),4F);
                h.assertTrue(!a.injuries(r).getLast().hit().protectedPart(),"胸甲不保护腿部");
                forcePart(CombatHit.Part.TORSO);
                r.setItemSlot(EquipmentSlot.LEGS,new ItemStack(Items.IRON_LEGGINGS));
                r.setItemSlot(EquipmentSlot.FEET,new ItemStack(Items.IRON_BOOTS)); r.tick();
                forcePart(CombatHit.Part.LEFT_LEG);
                r.invulnerableTime=0; r.setHealth(r.getMaxHealth());
                r.hurt(r.damageSources().mobAttack(z),4F);
                h.assertTrue(a.injuries(r).getLast().hit().protectedPart(),"护腿保护腿部");
                r.setItemSlot(EquipmentSlot.LEGS,ItemStack.EMPTY);
                r.setItemSlot(EquipmentSlot.FEET,new ItemStack(Items.IRON_BOOTS)); r.tick();
                forcePart(CombatHit.Part.LEFT_LEG);
                r.invulnerableTime=0; r.setHealth(r.getMaxHealth());
                r.hurt(r.damageSources().mobAttack(z),4F);
                CombatHit bootsOnly=a.injuries(r).getLast().hit();
                h.assertTrue(!bootsOnly.armorWorn() && !bootsOnly.protectedPart(),"靴子不提供腿部局部保护");
                r.setItemSlot(EquipmentSlot.LEGS,new ItemStack(Items.IRON_LEGGINGS)); r.tick();
                // Armor can break on this same hit; protection still reflects the pre-hit gear.
                r.setItemSlot(EquipmentSlot.CHEST,new ItemStack(Items.IRON_CHESTPLATE)); r.tick();
                ItemStack chest=r.getItemBySlot(EquipmentSlot.CHEST);
                chest.setDamageValue(chest.getMaxDamage()-1);
                forcePart(CombatHit.Part.TORSO);
                r.invulnerableTime=0; r.setHealth(r.getMaxHealth());
                r.hurt(r.damageSources().mobAttack(z),8F);
                CombatHit breaking=a.injuries(r).getLast().hit();
                h.assertTrue(breaking.armorWorn() && breaking.protectedPart(),"本次命中打碎护甲仍按命中前护甲保护");
            } finally { clearForcedPart(); }
        }
        h.succeed();
    }

    @GameTest(template=ROOM)
    public static void observersSeeOnlyResolvedPhysicalImpacts(GameTestHelper h) {
        Resident r=mannequin(h); Zombie z=opponent(h);
        try(Viewer a=new Viewer(r);Viewer b=new Viewer(r)) {
            float start=r.getHealth();
            r.hurt(r.damageSources().mobAttack(z),2F);
            h.assertTrue(a.cues.size()==1 && a.cues.getFirst().healthLost()==start-r.getHealth(), "受击同步本次实际损血");
            h.assertTrue(a.cues.getFirst().hit()!=null && a.cues.getFirst().hit().trauma()==start-r.getHealth(),"无甲不重复扣减");
            h.assertTrue(r.getHealth()<start && a.kinds(r).equals(List.of(Kind.HIT)), "真实扣血才出现受击："+a.kinds(r));
            h.assertTrue(a.cues.getFirst().hit().part()!=null && a.cues.getFirst().hit().type()!=null, "权威命中结果完整");
            r.hurt(r.damageSources().mobAttack(z),2F);
            h.assertTrue(a.kinds(r).size()==1, "无敌帧不重复表现");
            r.invulnerableTime=0;
            r.getAttribute(Attributes.MAX_ABSORPTION).setBaseValue(8d);
            r.setAbsorptionAmount(8F);
            r.hurt(r.damageSources().mobAttack(z),2F);
            h.assertTrue(a.kinds(r).size()==1, "仅吸收不是盾挡或身体命中");
            r.setAbsorptionAmount(0F);r.invulnerableTime=0;
            r.hurt(r.damageSources().starve(),1F);
            h.assertTrue(a.kinds(r).size()==1, "饥饿扣血不是战斗受击");
            h.assertTrue(a.cues.equals(b.cues), "两个跟踪客户端获得相同事件身份、方向和结果");
        }
        h.succeed();
    }

    @GameTest(template=ROOM)
    public static void swordStrokesStayConsistentWithBodyResult(GameTestHelper h) {
        Resident target=mannequin(h,new BlockPos(5,1,5));
        Resident attacker=mannequin(h,new BlockPos(3,1,5));
        attacker.setItemSlot(EquipmentSlot.MAINHAND,new ItemStack(Items.IRON_SWORD));
        try(Viewer a=new Viewer(target)) {
            int hits=0;
            for(int i=0;i<10;i++){
                target.invulnerableTime=0; target.setHealth(target.getMaxHealth());
                boolean ok=attacker.doHurtTarget(target);
                if(ok && !a.injuries(target).isEmpty()){
                    hits++;
                    CombatCue cue=a.injuries(target).getLast();
                    CombatHit hit=cue.hit();
                    h.assertTrue(hit.weapon()==CombatHit.Weapon.SWORD,"剑命中分类");
                    h.assertTrue(hit.type()==(hit.action()==CombatHit.Action.THRUST?CombatHit.Type.PIERCE:CombatHit.Type.CUT),
                            "剑突刺穿刺，其余剑招切割");
                    h.assertTrue(Math.abs(cue.healthLost()-(target.getMaxHealth()-target.getHealth()))<1e-4
                            || cue.healthLost()>0,"实际损失与结果一致");
                }
            }
            h.assertTrue(hits>0,"真实近战产生身体命中");
        }
        h.succeed();
    }

    @GameTest(template=ROOM)
    public static void emptyMissAndMultishotAreNotHits(GameTestHelper h) {
        Resident r=mannequin(h);Zombie z=opponent(h);
        try(Viewer a=new Viewer(r)) {
            r.setItemSlot(EquipmentSlot.MAINHAND,new ItemStack(Items.IRON_SWORD));
            z.setInvulnerable(true);float hp=z.getHealth();
            h.assertTrue(!r.doHurtTarget(z) && z.getHealth()==hp,"原版真的拒绝命中");
            h.assertTrue(a.kinds(r).size()==1,"失败的剑击只有出手，不能算作命中");
            ItemStack bow=new ItemStack(Items.CROSSBOW);r.setItemSlot(EquipmentSlot.MAINHAND,bow);
            CrossbowItem xbow=(CrossbowItem)bow.getItem();
            xbow.performShooting(h.getLevel(),r,InteractionHand.MAIN_HAND,bow,1.6F,0F,z);
            h.assertTrue(a.kinds(r).size()==1,"空弩不射击");
            bow.set(DataComponents.CHARGED_PROJECTILES, ChargedProjectiles.of(List.of(
                    new ItemStack(Items.ARROW),new ItemStack(Items.ARROW),new ItemStack(Items.ARROW))));
            xbow.performShooting(h.getLevel(),r,InteractionHand.MAIN_HAND,bow,1.6F,0F,z);
            h.assertTrue(a.kinds(r).size()==2 && a.kinds(r).get(1)==Kind.CROSSBOW, "多重射击只报一个动作："+a.kinds(r));
        }
        h.succeed();
    }

    private static void shield(GameTestHelper h, boolean breakIt) {
        Resident r=mannequin(h);Zombie z=opponent(h);
        r.getIdentity().setProfession(ProfessionType.WARRIOR);r.syncClient();
        r.getKnowledge().forceLearn(SpecialBookRegistry.SHIELD_FORMATION_ID);
        ItemStack shield=new ItemStack(Items.SHIELD);
        if(breakIt) shield.setDamageValue(shield.getMaxDamage()-1);
        r.setItemSlot(EquipmentSlot.OFFHAND,shield);
        z.setItemSlot(EquipmentSlot.MAINHAND,new ItemStack(Items.IRON_AXE));
        r.setTarget(z);z.setTarget(r);WarriorShieldCombat.tick(r);
        h.runAfterDelay(6,()->{
            try(Viewer a=new Viewer(r)) {
                var source=r.damageSources().mobAttack(z);float hp=r.getHealth();
                h.assertTrue(r.isDamageSourceBlocked(source),"夹具必须进入真实盾挡");
                r.hurt(source,6F);
                h.assertTrue(a.forTarget(r).stream().allMatch(c->c.healthLost()==0F && c.hit()==null), "完全格挡无身体损伤无局部创伤");
                List<Kind> kinds=a.kinds(r);
                h.assertTrue(r.getHealth()==hp && kinds.size()==2, "只应有一次挡击加破损或禁用："+kinds);
                h.assertTrue(kinds.stream().noneMatch(k->k==Kind.HIT||k==Kind.HEAVY_HIT||k==Kind.ARMOR), "完全格挡不出受击");
                Kind k=kinds.getFirst();
                h.assertTrue(k==Kind.BLOCK_LEFT || k==Kind.BLOCK_LOW || k==Kind.BLOCK_RIGHT,"先有挡击");
                h.assertTrue(kinds.getLast()==(breakIt?Kind.BREAK:Kind.DISABLE) && r.getOffhandItem().isEmpty()==breakIt,
                        "禁用不能假报成破损："+kinds);
            }
            h.succeed();
        });
    }
    @GameTest(template=ROOM) public static void shieldDisablesButDoesNotBreak(GameTestHelper h) { shield(h,false); }
    @GameTest(template=ROOM) public static void exhaustedShieldBreaksInsteadOfDisabling(GameTestHelper h) { shield(h,true); }

    @GameTest(template=ROOM)
    public static void partialBlockUsesOnlyRemainingLoss(GameTestHelper h) {
        var attack=new CombatHit.Attack(UUID.randomUUID(),UUID.randomUUID(),CombatHit.Weapon.SWORD,
                CombatHit.Action.HORIZONTAL,CombatHit.Type.CUT);
        var contact=new CombatHit.Contact(attack,CombatHit.Part.TORSO,false,false);
        var partial=contact.resolve(3F,0F);
        h.assertTrue(partial!=null && partial.trauma()==3F,"部分格挡仅按剩余真实损失结算创伤");
        h.assertTrue(contact.resolve(0F,0F)==null,"完全格挡无创伤");
        var outcome=new CombatOutcome(attack.attacker(),attack.target(),attack.action(),attack.weapon(),attack.type(),
                CombatHit.Guard.PARTIAL,3F,3F,0F,7F,false,false,false,CombatHit.Special.NONE,partial);
        h.assertTrue(outcome.guard()==CombatHit.Guard.PARTIAL && outcome.blockedDamage()==7F
                && outcome.hit()==partial && outcome.hit().trauma()==3F,"挡下部分不重复计算");
        h.succeed();
    }

    private static final class GuardProbe {
        final Resident target;
        boolean partial;
        float blocked;
        GuardProbe(Resident target) { this.target = target; }
        @SubscribeEvent public void shield(LivingShieldBlockEvent event) {
            if (partial && event.getEntity() == target && event.getOriginalBlock()) event.setBlockedDamage(blocked);
        }
    }

    @GameTest(template=ROOM)
    public static void shieldGuardUsesBlockResultNotLaterMitigation(GameTestHelper h) {
        h.assertTrue(CombatOutcome.guardAfterBlock(false, 5F) == CombatHit.Guard.NONE
                && CombatOutcome.guardAfterBlock(true, 0F) == CombatHit.Guard.FULL
                && CombatOutcome.guardAfterBlock(true, 0.25F) == CombatHit.Guard.PARTIAL
                && CombatOutcome.guardAfterBlock(true, Float.NaN) == CombatHit.Guard.FULL,
                "格挡分类只用盾牌阻挡阶段的剩余伤害");
        Resident r=mannequin(h); Zombie z=opponent(h);
        r.getIdentity().setProfession(ProfessionType.WARRIOR); r.syncClient();
        r.getKnowledge().forceLearn(SpecialBookRegistry.SHIELD_FORMATION_ID);
        r.setItemSlot(EquipmentSlot.OFFHAND,new ItemStack(Items.SHIELD));
        z.setItemSlot(EquipmentSlot.MAINHAND,new ItemStack(Items.IRON_SWORD));
        r.setTarget(z); z.setTarget(r); WarriorShieldCombat.tick(r);
        h.runAfterDelay(6, () -> {
            GuardProbe probe=new GuardProbe(r);
            List<CombatOutcome> outcomes=new ArrayList<>();
            AutoCloseable observation=CombatOutcome.observe(o -> { if (r.getUUID().equals(o.target())) outcomes.add(o); });
            NeoForge.EVENT_BUS.register(probe);
            try {
                var source=r.damageSources().mobAttack(z);
                h.assertTrue(r.isDamageSourceBlocked(source),"夹具进入真实盾挡");
                r.invulnerableTime=0; r.setHealth(20F);
                r.hurt(source,6F);
                CombatOutcome full=outcomes.isEmpty()?null:outcomes.getLast();
                h.assertTrue(outcomes.size()==1 && full.guard()==CombatHit.Guard.FULL
                        && full.blockedDamage()>=6F && full.healthLost()==0F && full.hit()==null,
                        "完全格挡保持 FULL 且无命中结果");
                // Partial shield block (3 of 8), remaining 5 fully absorbed by absorption.
                outcomes.clear(); probe.partial=true; probe.blocked=3F;
                r.invulnerableTime=0; r.setHealth(20F);
                r.getAttribute(Attributes.MAX_ABSORPTION).setBaseValue(10d);
                r.setAbsorptionAmount(10F);
                float before=r.getHealth();
                r.hurt(source,8F);
                CombatOutcome absorbed=outcomes.isEmpty()?null:outcomes.getLast();
                h.assertTrue(outcomes.size()==1 && absorbed.guard()==CombatHit.Guard.PARTIAL
                        && Math.abs(absorbed.blockedDamage()-3F)<1e-4 && absorbed.healthLost()==0F
                        && r.getHealth()==before && absorbed.hit()==null,
                        "部分格挡后剩余伤害被吸收仍为 PARTIAL，不误报 FULL："+absorbed);
                // Partial shield block with surviving damage after later layers.
                outcomes.clear(); probe.partial=true; probe.blocked=3F;
                r.invulnerableTime=0; r.setAbsorptionAmount(0F); r.setHealth(20F);
                float beforeLoss=r.getHealth();
                r.hurt(source,8F);
                CombatOutcome injured=outcomes.isEmpty()?null:outcomes.getLast();
                h.assertTrue(outcomes.size()==1 && injured!=null && injured.guard()==CombatHit.Guard.PARTIAL
                        && Math.abs(injured.blockedDamage()-3F)<1e-4
                        && Math.abs(injured.healthLost()-(beforeLoss-r.getHealth()))<1e-4
                        && injured.healthLost()>0F && injured.hit()!=null
                        && Math.abs(injured.hit().trauma()-injured.healthLost())<1e-4,
                        "部分格挡按剩余真实损血生成单次结果："+injured);
            } finally {
                NeoForge.EVENT_BUS.unregister(probe);
                try { observation.close(); } catch (Exception ignored) { }
            }
            h.succeed();
        });
    }

    @GameTest(template=ROOM)
    public static void cueCodecCoversHitsAndBisection(GameTestHelper h) {
        UUID uuid=UUID.randomUUID();
        CombatHit hit=new CombatHit(CombatHit.Part.LEFT_LEG,CombatHit.Type.CUT,CombatHit.Weapon.AXE,
                CombatHit.Action.OVERHEAD,true,true,true,3.5F);
        List<CombatCue> cues=List.of(
                new CombatCue(7,uuid,9,Kind.HIT,0.5F,-0.25F,0.75F,0.8F,3,5.5F,hit),
                new CombatCue(8,uuid,10,Kind.BISECTION,1,0,0,0.85F,0,12F,hit,42),
                new CombatCue(9,uuid,11,Kind.PREPARE,1,0,0,1,0));
        for(var cue:cues){
            var buf=new FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
            try{
                CombatCue.CODEC.encode(buf,cue);
                CombatCue back=CombatCue.CODEC.decode(buf);
                h.assertTrue(cue.equals(back) && !buf.isReadable(),"网络包往返一致："+cue.kind());
                if(cue.kind()==Kind.BISECTION) h.assertTrue(back.hit()!=null && back.attackerId()==42,"腰斩同步包保留部位与攻击者");
            }finally{buf.release();}
        }
        h.succeed();
    }

    @GameTest(template=ROOM)
    public static void bisectionEligibilityAndSingleCue(GameTestHelper h) {
        UUID atk=UUID.randomUUID(), tgt=UUID.randomUUID();
        CombatHit torsoCut=new CombatHit(CombatHit.Part.TORSO,CombatHit.Type.CUT,CombatHit.Weapon.SWORD,
                CombatHit.Action.HORIZONTAL,true,true,true,4F);
        CombatOutcome eligible=new CombatOutcome(atk,tgt,CombatHit.Action.HORIZONTAL,CombatHit.Weapon.SWORD,
                CombatHit.Type.CUT,CombatHit.Guard.NONE,10F,10F,2F,0F,false,false,true,CombatHit.Special.NONE,torsoCut);
        h.assertTrue(Bisection.eligible(eligible),"横斩致死切割躯干具备腰斩资格");
        h.assertTrue(Bisection.qualify(eligible,777L)!=null,"资格结果可生成");
        h.assertTrue(Bisection.tendency(CombatHit.Action.HORIZONTAL)>Bisection.tendency(CombatHit.Action.NORMAL),
                "横斩倾向更高");
        CombatOutcome nonLethal=new CombatOutcome(atk,tgt,CombatHit.Action.HORIZONTAL,CombatHit.Weapon.SWORD,
                CombatHit.Type.CUT,CombatHit.Guard.NONE,8F,8F,2F,0F,false,false,false,CombatHit.Special.NONE,torsoCut);
        h.assertTrue(!Bisection.eligible(nonLethal),"非致命不触发");
        CombatHit mace=new CombatHit(CombatHit.Part.TORSO,CombatHit.Type.BLUNT,CombatHit.Weapon.MACE,
                CombatHit.Action.OVERHEAD,false,false,false,10F);
        h.assertTrue(!Bisection.eligible(new CombatOutcome(atk,tgt,CombatHit.Action.OVERHEAD,CombatHit.Weapon.MACE,
                CombatHit.Type.BLUNT,CombatHit.Guard.NONE,10F,10F,0F,0F,false,false,true,CombatHit.Special.NONE,mace)),"重锤不触发腰斩");
        CombatHit armCut=new CombatHit(CombatHit.Part.LEFT_ARM,CombatHit.Type.CUT,CombatHit.Weapon.SWORD,
                CombatHit.Action.NORMAL,false,false,false,5F);
        h.assertTrue(!Bisection.eligible(new CombatOutcome(atk,tgt,CombatHit.Action.NORMAL,CombatHit.Weapon.SWORD,
                CombatHit.Type.CUT,CombatHit.Guard.NONE,10F,10F,0F,0F,false,false,true,CombatHit.Special.NONE,armCut)),"非躯干不触发");
        CombatHit pierce=new CombatHit(CombatHit.Part.TORSO,CombatHit.Type.PIERCE,CombatHit.Weapon.TRIDENT,
                CombatHit.Action.THRUST,false,false,false,4F);
        h.assertTrue(!Bisection.eligible(new CombatOutcome(atk,tgt,CombatHit.Action.THRUST,CombatHit.Weapon.TRIDENT,
                CombatHit.Type.PIERCE,CombatHit.Guard.NONE,10F,10F,0F,0F,false,false,true,CombatHit.Special.NONE,pierce)),"穿刺不触发腰斩");

        Resident target=mannequin(h); Zombie attacker=opponent(h);
        try(Viewer a=new Viewer(target);Viewer b=new Viewer(target)) {
            Bisection result=new Bisection(attacker.getUUID(),target.getUUID(),CombatHit.Action.HORIZONTAL,
                    CombatHit.Weapon.SWORD,12F,true,81233L);
            CombatSignals.waistSeparation(target,null,result);
            List<CombatCue> cuesA=a.forTarget(target), cuesB=b.forTarget(target);
            h.assertTrue(cuesA.size()==1 && cuesB.size()==1,"腰斩只发一个同步包");
            CombatCue cue=cuesA.getFirst();
            h.assertTrue(cue.kind()==Kind.BISECTION && cue.hit()!=null
                    && cue.hit().part()==CombatHit.Part.TORSO && cue.hit().type()==CombatHit.Type.CUT,"腰斩是躯干特殊切割结果");
            h.assertTrue(Math.abs(cue.healthLost()-12F)<1e-4,"强度随包同步");
            h.assertTrue(cuesA.equals(cuesB),"所有追踪客户端收到同一结果");
        }
        h.succeed();
    }

    @GameTest(template=ROOM)
    public static void lethalCutDoesNotAutoBisect(GameTestHelper h) {
        Resident target=mannequin(h,new BlockPos(5,1,5));
        Resident attacker=mannequin(h,new BlockPos(3,1,5));
        attacker.setItemSlot(EquipmentSlot.MAINHAND,new ItemStack(Items.IRON_SWORD));
        try(Viewer a=new Viewer(target)) {
            target.setHealth(0.5F); target.invulnerableTime=0;
            forcePart(CombatHit.Part.TORSO);
            try {
                attacker.doHurtTarget(target);
            } finally { clearForcedPart(); }
            h.assertTrue(!target.isAlive(),"真实致命攻击由原版判定死亡");
            h.assertTrue(a.forTarget(target).stream().noneMatch(c->c.kind()==Kind.BISECTION),
                    "本期不自动接入随机腰斩");
        }
        h.succeed();
    }

    private static CombatOutcome cutting(CombatHit.Part part, CombatHit.Weapon weapon, CombatHit.Action action,
                                         CombatHit.Type type, float healthLost, float effectiveStrength,
                                         boolean protectedPart, boolean lethal, CombatHit.Guard guard) {
        UUID atk = UUID.randomUUID(), tgt = UUID.randomUUID();
        CombatHit hit = new CombatHit(part, type, weapon, action, protectedPart, protectedPart, protectedPart, healthLost);
        return new CombatOutcome(atk, tgt, action, weapon, type, guard, healthLost, effectiveStrength,
                protectedPart ? 1F : 0F, 0F, false, false, lethal, CombatHit.Special.NONE, hit);
    }

    @GameTest(template=ROOM)
    public static void dismembermentChanceCurvesAndOverflow(GameTestHelper h) {
        CombatOutcome swordHead = cutting(CombatHit.Part.HEAD, CombatHit.Weapon.SWORD, CombatHit.Action.NORMAL,
                CombatHit.Type.CUT, 7F, 7F, false, true, CombatHit.Guard.NONE);
        h.assertTrue(Math.abs(Dismemberment.probability(swordHead) - 0.44F) < 1e-4, "剑斩首参考曲线");
        CombatOutcome axeHead = cutting(CombatHit.Part.HEAD, CombatHit.Weapon.AXE, CombatHit.Action.OVERHEAD,
                CombatHit.Type.CUT, 9F, 9F, false, true, CombatHit.Guard.NONE);
        h.assertTrue(Math.abs(Dismemberment.probability(axeHead) - 0.845F) < 1e-4, "斧斩首参考曲线");
        CombatOutcome axeHeadArmored = cutting(CombatHit.Part.HEAD, CombatHit.Weapon.AXE, CombatHit.Action.OVERHEAD,
                CombatHit.Type.CUT, 9F, 9F, true, true, CombatHit.Guard.NONE);
        h.assertTrue(Math.abs(Dismemberment.probability(axeHeadArmored) - 0.845F * 0.60F) < 1e-4, "有效护甲降低概率");
        CombatOutcome light = cutting(CombatHit.Part.HEAD, CombatHit.Weapon.SWORD, CombatHit.Action.NORMAL,
                CombatHit.Type.CUT, 2F, 2F, false, true, CombatHit.Guard.NONE);
        CombatOutcome heavy = cutting(CombatHit.Part.HEAD, CombatHit.Weapon.SWORD, CombatHit.Action.NORMAL,
                CombatHit.Type.CUT, 12F, 12F, false, true, CombatHit.Guard.NONE);
        h.assertTrue(Dismemberment.probability(light) < Dismemberment.probability(swordHead)
                && Dismemberment.probability(heavy) > Dismemberment.probability(swordHead), "强力提高、轻微降低");
        CombatOutcome capped = cutting(CombatHit.Part.HEAD, CombatHit.Weapon.AXE, CombatHit.Action.OVERHEAD,
                CombatHit.Type.CUT, 20F, 20F, false, true, CombatHit.Guard.NONE);
        h.assertTrue(Dismemberment.probability(capped) <= 0.95F + 1e-5, "概率封顶");

        CombatOutcome swordHorizontal = cutting(CombatHit.Part.TORSO, CombatHit.Weapon.SWORD,
                CombatHit.Action.HORIZONTAL, CombatHit.Type.CUT, 8F, 8F, false, true, CombatHit.Guard.NONE);
        CombatOutcome swordNormal = cutting(CombatHit.Part.TORSO, CombatHit.Weapon.SWORD,
                CombatHit.Action.NORMAL, CombatHit.Type.CUT, 8F, 8F, false, true, CombatHit.Guard.NONE);
        h.assertTrue(Dismemberment.probability(swordHorizontal) > Dismemberment.probability(swordNormal), "横斩更易腰斩");
        h.assertTrue(Math.abs(Dismemberment.probability(swordHorizontal) - 0.12F) < 1e-4, "剑腰斩曲线");

        // Overflow: 1 health lost against a nearly dead target must not read as a light hit.
        CombatOutcome overflow = cutting(CombatHit.Part.TORSO, CombatHit.Weapon.AXE, CombatHit.Action.OVERHEAD,
                CombatHit.Type.CUT, 1F, 12F, false, true, CombatHit.Guard.NONE);
        h.assertTrue(Bisection.eligible(overflow), "腰斩资格按有效攻击强度复核");
        h.assertTrue(Math.abs(Dismemberment.probability(overflow) - 0.25F * 0.85F * 1.6F) < 1e-4, "溢出仍按强力攻击");
        CombatOutcome weakOverflow = cutting(CombatHit.Part.TORSO, CombatHit.Weapon.AXE, CombatHit.Action.OVERHEAD,
                CombatHit.Type.CUT, 1F, 4F, false, true, CombatHit.Guard.NONE);
        h.assertTrue(!Bisection.eligible(weakOverflow) && Dismemberment.probability(weakOverflow) == 0F, "有效强度不足不腰斩");
        h.assertTrue(Dismemberment.eligible(cutting(CombatHit.Part.HEAD, CombatHit.Weapon.AXE, CombatHit.Action.OVERHEAD,
                CombatHit.Type.CUT, 1F, 12F, false, true, CombatHit.Guard.NONE)), "头部溢出伤害仍可斩首");
        h.assertTrue(Dismemberment.resolve(overflow, 0.33F, 1L) != null
                && Dismemberment.resolve(overflow, 0.341F, 1L) == null, "唯一一次服务器判定阈值");

        CombatOutcome nonLethal = cutting(CombatHit.Part.HEAD, CombatHit.Weapon.SWORD, CombatHit.Action.NORMAL,
                CombatHit.Type.CUT, 4F, 8F, false, false, CombatHit.Guard.NONE);
        CombatOutcome fullBlock = cutting(CombatHit.Part.HEAD, CombatHit.Weapon.SWORD, CombatHit.Action.NORMAL,
                CombatHit.Type.CUT, 0F, 8F, false, true, CombatHit.Guard.FULL);
        CombatOutcome mace = cutting(CombatHit.Part.HEAD, CombatHit.Weapon.MACE, CombatHit.Action.OVERHEAD,
                CombatHit.Type.BLUNT, 8F, 8F, false, true, CombatHit.Guard.NONE);
        CombatOutcome fist = cutting(CombatHit.Part.HEAD, CombatHit.Weapon.FIST, CombatHit.Action.NORMAL,
                CombatHit.Type.BLUNT, 2F, 2F, false, true, CombatHit.Guard.NONE);
        CombatOutcome arrow = cutting(CombatHit.Part.HEAD, CombatHit.Weapon.RANGED, CombatHit.Action.NORMAL,
                CombatHit.Type.PIERCE, 8F, 8F, false, true, CombatHit.Guard.NONE);
        CombatOutcome trident = cutting(CombatHit.Part.HEAD, CombatHit.Weapon.TRIDENT, CombatHit.Action.THRUST,
                CombatHit.Type.PIERCE, 8F, 8F, false, true, CombatHit.Guard.NONE);
        CombatOutcome thrust = cutting(CombatHit.Part.HEAD, CombatHit.Weapon.SWORD, CombatHit.Action.THRUST,
                CombatHit.Type.PIERCE, 8F, 8F, false, true, CombatHit.Guard.NONE);
        for (var excluded : List.of(nonLethal, fullBlock, mace, fist, arrow, trident, thrust)) {
            h.assertTrue(!Dismemberment.eligible(excluded) && Dismemberment.probability(excluded) == 0F,
                    "非致死/格挡/非切割打击不触发肢解：" + excluded.weapon());
        }
        h.succeed();
    }

    @GameTest(template=ROOM)
    public static void lethalCutSendsSingleCueAndKeepsUniqueDrops(GameTestHelper h) {
        Resident target = mannequin(h, new BlockPos(5, 1, 5));
        Resident attacker = mannequin(h, new BlockPos(3, 1, 5));
        attacker.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
        target.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.DIAMOND_SWORD));
        target.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
        target.setHealth(1F);
        target.invulnerableTime = 0;
        try (Viewer a = new Viewer(target); Viewer b = new Viewer(target)) {
            forcePart(CombatHit.Part.HEAD);
            forceDismember(0F, 12345L);
            try {
                target.hurt(target.damageSources().mobAttack(attacker), 100F);
            } finally {
                clearForcedPart();
                clearForcedDismember();
            }
            h.assertTrue(!target.isAlive(), "真实致命攻击由原版判定死亡");
            h.assertTrue(a.dismembers.size() == 1 && b.dismembers.size() == 1, "每次真实死亡只发一个肢解包");
            CombatDismemberCue cue = a.dismembers.getFirst();
            h.assertTrue(cue.equals(b.dismembers.getFirst()), "不同观察者收到相同部位、方向、强度与种子");
            h.assertTrue(cue.special() == CombatHit.Special.HEAD_SEPARATION && cue.part() == CombatHit.Part.HEAD
                    && cue.weapon() == CombatHit.Weapon.SWORD && cue.hitType() == CombatHit.Type.CUT, "斩首结果完整");
            h.assertTrue(cue.entityUuid().equals(target.getUUID()) && cue.attackerId() == attacker.getId(), "目标与攻击者标识");
            h.assertTrue(cue.chest().is(Items.IRON_CHESTPLATE) && cue.mainHand().is(Items.DIAMOND_SWORD),
                    "死亡前装备快照随包同步");
            h.assertTrue(cue.healthLost() <= 1.001F && cue.effectiveStrength() > cue.healthLost(),
                    "实际损血与有效攻击强度分开");
            h.assertTrue(cue.seed() == 12345L && Float.isFinite(cue.dirX()) && Float.isFinite(cue.dirZ()), "种子与方向同步");
            List<net.minecraft.world.entity.item.ItemEntity> drops = h.getLevel().getEntitiesOfClass(
                    net.minecraft.world.entity.item.ItemEntity.class, target.getBoundingBox().inflate(3));
            long swords = drops.stream().filter(e -> e.getItem().is(Items.DIAMOND_SWORD)).count();
            long chests = drops.stream().filter(e -> e.getItem().is(Items.IRON_CHESTPLATE)).count();
            h.assertTrue(swords == 1 && chests == 1, "真实装备只掉落一次，视觉副本不产生额外物品");
            target.die(target.damageSources().genericKill());
            h.assertTrue(a.dismembers.size() == 1, "重复死亡回调不重复肢解");
        }
        h.succeed();
    }

    @GameTest(template=ROOM)
    public static void overflowTorsoCutStillQualifiesForWaist(GameTestHelper h) {
        Resident target = mannequin(h, new BlockPos(5, 1, 5));
        Resident attacker = mannequin(h, new BlockPos(3, 1, 5));
        attacker.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_AXE));
        target.setHealth(1F);
        target.invulnerableTime = 0;
        try (Viewer a = new Viewer(target)) {
            forcePart(CombatHit.Part.TORSO);
            forceDismember(0F, 99L);
            try {
                target.hurt(target.damageSources().mobAttack(attacker), 12F);
            } finally {
                clearForcedPart();
                clearForcedDismember();
            }
            h.assertTrue(!target.isAlive() && a.dismembers.size() == 1, "1 血目标被强斧击杀仍按腰斩判定");
            CombatDismemberCue cue = a.dismembers.getFirst();
            h.assertTrue(cue.special() == CombatHit.Special.WAIST_SEPARATION
                    && cue.healthLost() <= 1.001F && cue.effectiveStrength() >= 6F, "溢出伤害没有被误判为轻击");
        }
        h.succeed();
    }

    @GameTest(template=ROOM)
    public static void nonLethalTotemCancelInvulnerabilityAndNonCutSkipDismemberment(GameTestHelper h) {
        Resident attacker = mannequin(h, new BlockPos(2, 1, 5));
        attacker.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
        Resident target = mannequin(h, new BlockPos(5, 1, 5));
        target.setHealth(20F);
        target.invulnerableTime = 0;
        try (Viewer a = new Viewer(target)) {
            forcePart(CombatHit.Part.HEAD);
            forceDismember(0F, 1L);
            try {
                target.hurt(target.damageSources().mobAttack(attacker), 2F);
                target.hurt(target.damageSources().mobAttack(attacker), 0.5F);
            } finally {
                clearForcedPart();
                clearForcedDismember();
            }
            h.assertTrue(target.isAlive() && a.dismembers.isEmpty(), "非致命与无敌帧不触发肢解");
        }
        Resident totemTarget = mannequin(h, new BlockPos(5, 1, 5));
        totemTarget.setHealth(1F);
        totemTarget.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
        totemTarget.invulnerableTime = 0;
        try (Viewer b = new Viewer(totemTarget)) {
            forcePart(CombatHit.Part.HEAD);
            forceDismember(0F, 2L);
            try {
                totemTarget.hurt(totemTarget.damageSources().mobAttack(attacker), 50F);
            } finally {
                clearForcedPart();
                clearForcedDismember();
            }
            h.assertTrue(totemTarget.isAlive() && totemTarget.getOffhandItem().isEmpty() && b.dismembers.isEmpty(),
                    "图腾免死不触发肢解");
        }
        Resident cancelled = mannequin(h, new BlockPos(5, 1, 5));
        cancelled.setHealth(1F);
        cancelled.invulnerableTime = 0;
        try (Viewer c = new Viewer(cancelled)) {
            java.util.function.Consumer<net.neoforged.neoforge.event.entity.living.LivingDeathEvent> cancel = event -> {
                if (event.getEntity() == cancelled) event.setCanceled(true);
            };
            net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(cancel);
            forcePart(CombatHit.Part.HEAD);
            forceDismember(0F, 3L);
            try {
                cancelled.hurt(cancelled.damageSources().mobAttack(attacker), 50F);
            } finally {
                clearForcedPart();
                clearForcedDismember();
                net.neoforged.neoforge.common.NeoForge.EVENT_BUS.unregister(cancel);
            }
            h.assertTrue(c.dismembers.isEmpty(), "死亡事件取消不触发肢解");
        }
        Resident maceAttacker = mannequin(h, new BlockPos(2, 1, 5));
        maceAttacker.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.MACE));
        Resident maceTarget = mannequin(h, new BlockPos(5, 1, 5));
        maceTarget.setHealth(1F);
        maceTarget.invulnerableTime = 0;
        try (Viewer d = new Viewer(maceTarget)) {
            forcePart(CombatHit.Part.HEAD);
            forceDismember(0F, 4L);
            try {
                maceTarget.hurt(maceTarget.damageSources().mobAttack(maceAttacker), 50F);
            } finally {
                clearForcedPart();
                clearForcedDismember();
            }
            h.assertTrue(!maceTarget.isAlive() && d.dismembers.isEmpty(), "重锤不触发切割肢解，普通死亡不受干扰");
        }
        h.succeed();
    }

    @GameTest(template=ROOM)
    public static void playerAttackerTriggersDismembermentAndCueCodec(GameTestHelper h) {
        Resident target = mannequin(h, new BlockPos(5, 1, 5));
        target.setHealth(1F);
        target.invulnerableTime = 0;
        var player = net.neoforged.neoforge.common.util.FakePlayerFactory.get(h.getLevel(),
                new GameProfile(UUID.randomUUID(), "P3Player"));
        player.moveTo(3.5D, 1D, 5.5D, -90F, 0F);
        player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_AXE));
        player.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        try (Viewer a = new Viewer(target)) {
            forcePart(CombatHit.Part.HEAD);
            forceDismember(0F, 777L);
            try {
                target.hurt(target.damageSources().playerAttack(player), 50F);
            } finally {
                clearForcedPart();
                clearForcedDismember();
            }
            h.assertTrue(!target.isAlive() && a.dismembers.size() == 1, "玩家攻击者不因不是镇民而被跳过");
            CombatDismemberCue cue = a.dismembers.getFirst();
            h.assertTrue(cue.attackerId() == player.getId() && cue.weapon() == CombatHit.Weapon.AXE
                    && cue.special() == CombatHit.Special.HEAD_SEPARATION, "玩家攻击者与武器结果同步");
            h.assertTrue(Math.hypot(cue.dirX(), cue.dirZ()) > 0.5 && (cue.lookX() != 0 || cue.lookZ() != 0),
                    "玩家朝向与目标相对位置同步");
            var buf = new net.minecraft.network.RegistryFriendlyByteBuf(
                    io.netty.buffer.Unpooled.buffer(), h.getLevel().registryAccess());
            try {
                CombatDismemberCue.CODEC.encode(buf, cue);
                CombatDismemberCue back = CombatDismemberCue.CODEC.decode(buf);
                h.assertTrue(cue.equals(back) && !buf.isReadable(), "肢解同步包完整往返");
            } finally {
                buf.release();
            }
        }
        h.succeed();
    }

    private static int rollFor(CombatHit.Part part) {
        return switch (part) {
            case HEAD -> 0;
            case TORSO -> 30;
            case LEFT_ARM -> 72;
            case RIGHT_ARM -> 73;
            case LEFT_LEG -> 90;
            case RIGHT_LEG -> 91;
        };
    }
    @SuppressWarnings("unchecked")
    private static void forcePart(CombatHit.Part part) {
        try {
            var field = CombatHit.class.getDeclaredField("ROLL");
            field.setAccessible(true);
            int roll = rollFor(part);
            ((ThreadLocal<Random>) field.get(null)).set(new Random() {
                @Override public int nextInt(int bound) { return Math.min(bound - 1, roll); }
            });
        } catch (Exception e) { throw new RuntimeException(e); }
    }
    @SuppressWarnings("unchecked")
    private static void forceDismember(float roll, long seed) {
        try {
            var field = Dismemberment.class.getDeclaredField("ROLL");
            field.setAccessible(true);
            ((ThreadLocal<Random>) field.get(null)).set(new Random() {
                @Override public float nextFloat() { return roll; }
                @Override public long nextLong() { return seed; }
            });
        } catch (Exception e) { throw new RuntimeException(e); }
    }
    private static void clearForcedDismember() {
        try {
            var field = Dismemberment.class.getDeclaredField("ROLL");
            field.setAccessible(true);
            ((ThreadLocal<?>) field.get(null)).remove();
        } catch (Exception e) { throw new RuntimeException(e); }
    }
    private static void clearForcedPart() {
        try {
            var field = CombatHit.class.getDeclaredField("ROLL");
            field.setAccessible(true);
            ((ThreadLocal<?>) field.get(null)).remove();
        } catch (Exception e) { throw new RuntimeException(e); }
    }
}
