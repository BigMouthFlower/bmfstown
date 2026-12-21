package com.bmf.bmfstown.workmanship;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.WorkshopCrafts;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.entity.projectile.ThrownPotion;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.PotionItem;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.level.BlockEvent;

/** Inspect only occupied visible slots, or a concrete use. No town/inventory scan, no chunk tickets. */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class WorkWitnesses {
    private WorkWitnesses() {}
    private static boolean visiblePlacement(ServerLevel level, Resident maker, net.minecraft.core.BlockPos at) {
        var eye=maker.getEyePosition(); var center=at.getCenter();
        double range=com.bmf.bmfstown.config.Config.AXIS_GEAR_RANGE.get();
        if (eye.distanceToSqr(center)>range*range || maker.getLookAngle().dot(center.subtract(eye))<0) return false;
        var ray=level.clip(new net.minecraft.world.level.ClipContext(eye,center,net.minecraft.world.level.ClipContext.Block.COLLIDER,
                net.minecraft.world.level.ClipContext.Fluid.NONE,maker));
        return ray.getType()==net.minecraft.world.phys.HitResult.Type.MISS || ray.getBlockPos().equals(at);
    }
    private static final EquipmentSlot[] VISIBLE = { EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND,
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET };
    @SubscribeEvent public static void tick(EntityTickEvent.Post e) {
        var entity = e.getEntity();
        if (!(entity.level() instanceof ServerLevel)) return;
        if (entity instanceof FireworkRocketEntity rocket && rocket.tickCount == 1
                && rocket.getOwner() instanceof LivingEntity user)
            WorkCredit.batchUse(user,ProfessionType.FIREWORKSMAN,null);
        if (entity instanceof ThrownPotion vial && vial.tickCount == 1
                && vial.getOwner() instanceof LivingEntity thrower) WorkCredit.observe(thrower,vial.getItem(),WorkCredit.Use.USE);
        if (!(entity instanceof LivingEntity wearer) || (wearer.tickCount + (long)wearer.getId()) % 100 != 0
                || !WorkCredit.subject(wearer)) return;
        for (var slot : VISIBLE) {
            var item = wearer.getItemBySlot(slot);
            // Merely carrying a potion is not using it. Drinking or throwing is observed separately.
            if (!item.isEmpty() && !(item.getItem() instanceof PotionItem)
                    && !item.is(com.bmf.bmfstown.sculpture.SculptureBlocks.ITEM.get())
                    && (com.bmf.bmfstown.entity.ArmorVisibility.mask(wearer) & com.bmf.bmfstown.entity.ArmorVisibility.bit(slot)) == 0)
                WorkCredit.observe(wearer,item, slot.getType()==EquipmentSlot.Type.HAND ? WorkCredit.Use.HOLD : WorkCredit.Use.WEAR);
        }
    }
    @SubscribeEvent public static void used(LivingEntityUseItemEvent.Finish e) {
        var user=e.getEntity();
        if (!WorkCredit.subject(user) || !(user.level() instanceof ServerLevel)) return;
        ItemStack product=e.getItem();
        if (product.getItem() instanceof PotionItem) WorkCredit.observe(user,product,WorkCredit.Use.DRINK);
        // Resident tavern orders have their own confirmed settlement, including the immediate path.
        else if (!(user instanceof Resident) && (product.is(Items.HONEY_BOTTLE) || product.is(Items.MILK_BUCKET)))
            WorkCredit.batchUse(user,ProfessionType.TAVERNKEEP,null);
    }
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void placed(BlockEvent.EntityPlaceEvent e) {
        if (e.isCanceled() || !(e.getLevel() instanceof ServerLevel level)
                || !(e.getEntity() instanceof LivingEntity builder) || !WorkCredit.subject(builder)) return;
        var state=e.getPlacedBlock();
        boolean sculpture=state.is(com.bmf.bmfstown.sculpture.SculptureBlocks.BLOCK.get());
        if (!sculpture && !WorkshopCrafts.isWhitelisted(state.getBlock().asItem())) return;
        var at=e.getPos().immutable();
        var placedSculpture=sculpture ? level.getBlockEntity(at) : null;
        // Read the committed world state, not a client preview or a subsequently cancelled placement.
        level.getServer().tell(new net.minecraft.server.TickTask(level.getServer().getTickCount(), () -> {
            if (!e.isCanceled() && level.hasChunkAt(at) && level.getBlockState(at).is(state.getBlock())
                    && builder.level()==level) {
                if (!sculpture) WorkCredit.batchUse(builder,ProfessionType.WORKER,null);
                else if (level.getBlockEntity(at)==placedSculpture && placedSculpture instanceof com.bmf.bmfstown.sculpture.SculptureBlockEntity block) {
                    var motif=block.motif();
                    if (motif.hasUUID("Author") && level.getEntity(motif.getUUID("Author")) instanceof Resident maker
                            && visiblePlacement(level,maker,at)) {
                        var product=new ItemStack(state.getBlock().asItem());
                        WorkCredit.acknowledge(maker,builder,com.bmf.bmfstown.entity.domain.EventType.WORK_RECOGNIZED,product,WorkCredit.Use.PLACE);
                    }
                }
            }
        }));
    }
}
