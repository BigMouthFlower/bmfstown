package com.bmf.bmfstown.sculpture;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.material.MasonMaterials;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.*;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Block;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.bus.api.*;
import net.neoforged.neoforge.event.entity.player.*;
import java.util.Set;

/** One sketch stays on one physical piece of stone until the mason completes it. */
@EventBusSubscriber(modid=BmfTown.MOD_ID)
public final class SculptureCraft {
    private static final String SKETCH="SculptureSketch";
    public static final TagKey<Block> STONES=TagKey.create(Registries.BLOCK,ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID,"sculpture_stones"));
    private static final Set<String> SUBJECTS=Set.of("minecraft:cow","minecraft:sheep","minecraft:pig","minecraft:chicken","bmfstown:resident");
    public static boolean supports(ItemStack s){return !s.isEmpty() && s.getItem() instanceof BlockItem bi
        && !bi.getBlock().defaultBlockState().hasBlockEntity() && (MasonMaterials.familyOf(s)!=null || bi.getBlock().defaultBlockState().is(STONES));}
    static CompoundTag motif(ItemStack s,String key){return s.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag().getCompound(key);}
    public static boolean marked(ItemStack s){return s.has(DataComponents.CUSTOM_DATA) && !motif(s,SKETCH).isEmpty();}
    public static ItemStack example(ItemStack s,String subject){
        if(!supports(s)||!SUBJECTS.contains(subject))return ItemStack.EMPTY;
        ItemStack out=s.copyWithCount(1);CompoundTag t=new CompoundTag();
        t.putString("Subject",subject);t.putString("Material",BuiltInRegistries.BLOCK.getKey(((BlockItem)s.getItem()).getBlock()).toString());
        t.putBoolean("Relief",true);CustomData.update(DataComponents.CUSTOM_DATA,out,c->c.put(SKETCH,t));return out;
    }
    public static ItemStack result(ItemStack marked){
        if(!marked(marked)||!supports(marked))return ItemStack.EMPTY;
        CompoundTag t=motif(marked,SKETCH);if(!SUBJECTS.contains(t.getString("Subject")) ||
            !BuiltInRegistries.BLOCK.getKey(((BlockItem)marked.getItem()).getBlock()).toString().equals(t.getString("Material")))return ItemStack.EMPTY;
        t.remove("Author"); // A practice sketch or a JEI example does not establish authorship.
        return finished(t);
    }
    /** Called after the mason has completed the work and consumed the stone; never on transfer or repair. */
    public static void signCompletion(ItemStack carving,java.util.UUID maker){
        if(!carving.is(SculptureBlocks.ITEM.get()))return;
        var motif=motif(carving,"Sculpture");if(motif.isEmpty()||motif.hasUUID("Author"))return;
        motif.putUUID("Author",maker);CustomData.update(DataComponents.CUSTOM_DATA,carving,t->t.put("Sculpture",motif));
    }
    static ItemStack finished(CompoundTag motif){ItemStack out=new ItemStack(SculptureBlocks.ITEM.get());
        CustomData.update(DataComponents.CUSTOM_DATA,out,c->c.put("Sculpture",motif.copy()));return out;}
    /** Appearance evidence only: no stacks, inventories or recoverable equipment components. */
    public static void captureEquipment(CompoundTag motif, Resident subject) {
        CompoundTag equipment=new CompoundTag();
        int hidden=com.bmf.bmfstown.entity.ArmorVisibility.mask(subject);
        for(var slot:net.minecraft.world.entity.EquipmentSlot.values()){
            if(slot==net.minecraft.world.entity.EquipmentSlot.BODY || (hidden & com.bmf.bmfstown.entity.ArmorVisibility.bit(slot))!=0)continue;
            var stack=subject.getItemBySlot(slot);
            if(!stack.isEmpty())equipment.putString(slot.getName(),BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
        }
        if(subject.getMainArm()==net.minecraft.world.entity.HumanoidArm.LEFT)motif.putBoolean("LeftHanded",true);
        else motif.remove("LeftHanded");
        if(!equipment.isEmpty())motif.put("CarvedGear",equipment);
        else motif.remove("CarvedGear");
    }
    private static boolean mark(Player p,InteractionHand hand,Entity target){
        if(hand!=InteractionHand.MAIN_HAND||!p.isShiftKeyDown()||p.isSpectator())return false;
        ItemStack input=p.getItemInHand(hand);if(!supports(input))return false;
        var subject=BuiltInRegistries.ENTITY_TYPE.getKey(target.getType()).toString();
        ItemStack sample=example(input,subject);if(sample.isEmpty())return false;
        if(!p.level().isClientSide()){
            CompoundTag t=motif(sample,SKETCH);t.putString("Name",target.getName().getString());
            if(target instanceof Resident resident){t.putString("Skin",resident.getSkinId());captureEquipment(t,resident);}
            CustomData.update(DataComponents.CUSTOM_DATA,sample,c->c.put(SKETCH,t));
            input.shrink(1);if(input.isEmpty())p.setItemInHand(hand,sample);
            else if(!p.getInventory().add(sample))p.drop(sample,false);
            p.displayClientMessage(Component.translatable("message.bmfstown.sculpture.sketch",target.getName()),true);
        }
        return true;
    }
    @SubscribeEvent(priority=EventPriority.HIGHEST) public static void onEntity(PlayerInteractEvent.EntityInteract e){
        if(mark(e.getEntity(),e.getHand(),e.getTarget())){e.setCancellationResult(InteractionResult.SUCCESS);e.setCanceled(true);}}
    @SubscribeEvent(priority=EventPriority.HIGHEST) public static void onSpecific(PlayerInteractEvent.EntityInteractSpecific e){
        if(mark(e.getEntity(),e.getHand(),e.getTarget())){e.setCancellationResult(InteractionResult.SUCCESS);e.setCanceled(true);}}
    @SubscribeEvent public static void tooltip(ItemTooltipEvent e){
        ItemStack s=e.getItemStack();if(!s.has(DataComponents.CUSTOM_DATA))return;
        CompoundTag t=motif(s,SKETCH);if(!t.isEmpty())e.getToolTip().add(Component.translatable("tooltip.bmfstown.sculpture.sketch",t.getString("Name").isBlank()?t.getString("Subject"):t.getString("Name")));
        else {t=motif(s,"Sculpture");if(!t.isEmpty()){
            var mat=ResourceLocation.tryParse(t.getString("Material"));if(mat!=null)BuiltInRegistries.BLOCK.getOptional(mat).ifPresent(b->e.getToolTip().add(b.getName()));
            if(!t.getString("Name").isBlank())e.getToolTip().add(Component.literal(t.getString("Name")));}}
    }
    private SculptureCraft(){}
}
