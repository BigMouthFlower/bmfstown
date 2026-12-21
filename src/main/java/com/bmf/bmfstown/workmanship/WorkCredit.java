package com.bmf.bmfstown.workmanship;

import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.Events;
import com.bmf.bmfstown.entity.domain.EventType;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import com.bmf.bmfstown.entity.profile.PersonalityFormulas;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.config.Config;
import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.leisure.FamiliarFaces;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.PotionItem;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.entity.BrewingStandBlockEntity;
import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/** Unobtrusive provenance on individual products. Batch goods retain vanilla stacking. */
public final class WorkCredit {
    private WorkCredit() {}
    private static final String MAKER = "bmfstown:work_maker", KIND = "bmfstown:work_item";
    private static final String PROCESSOR = "bmfstown:work_processor", PROCESSOR_KIND = "bmfstown:work_processor_item";
    public enum Use { HOLD, WEAR, DRINK, USE, PLACE }
    private static final String RETRY = "bmfstown:work_notice_after";
    private record Reagent(UUID maker, WeakReference<ItemStack> stack) {}
    private record Receipt(UUID server, WeakReference<ItemStack> hand, int count) {}
    private static final Map<BrewingStandBlockEntity, Reagent> BREW = java.util.Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<LivingEntity, Receipt> SERVED = new WeakHashMap<>();

    public static boolean individual(ItemStack stack) {
        return !stack.isEmpty() && stack.getMaxStackSize() == 1 &&
                (stack.getItem() instanceof PotionItem || stack.has(DataComponents.TOOL)
                || stack.isDamageableItem());
    }
    public static UUID maker(ItemStack stack) {
        var data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return null;
        var nbt = data.copyTag();
        if (stack.is(com.bmf.bmfstown.sculpture.SculptureBlocks.ITEM.get())) {
            var motif=nbt.getCompound("Sculpture");
            return motif.hasUUID("Author") ? motif.getUUID("Author") : null;
        }
        if (!individual(stack)) return null;
        return nbt.hasUUID(MAKER) && BuiltInRegistries.ITEM.getKey(stack.getItem()).toString()
                .equals(nbt.getString(KIND)) ? nbt.getUUID(MAKER) : null;
    }
    /** The last completed specialty replaces the previous one. No credit history is stored. */
    public static void processed(Resident smith, ItemStack stack, String operation) {
        if (stack.isEmpty() || stack.getMaxStackSize()!=1) return;
        if (!(operation.equals("temper") || operation.equals("quench")
                || com.bmf.bmfstown.smith.SmithGear.PARTS.contains(operation))) return;
        if (!com.bmf.bmfstown.smith.SmithGear.has(stack,operation)) return;
        CustomData.update(DataComponents.CUSTOM_DATA,stack,tag -> {
            tag.putUUID(PROCESSOR,smith.getUUID());
            tag.putString(PROCESSOR_KIND,BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
        });
    }
    public static UUID processor(ItemStack stack) {
        var data=stack.get(DataComponents.CUSTOM_DATA);
        if (data==null || !data.contains(PROCESSOR)) return null;
        var tag=data.copyTag();
        return tag.hasUUID(PROCESSOR) && BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals(tag.getString(PROCESSOR_KIND))
                ? tag.getUUID(PROCESSOR) : null;
    }
    /** Called for fresh output, never a repair, collection, delivery or item examination. */
    public static ItemStack produced(Resident resident, ItemStack result) {
        return label(resident.getUUID(),result);
    }
    private static ItemStack label(UUID creator, ItemStack result) {
        if (!individual(result) || maker(result) != null) return result;
        CustomData.update(DataComponents.CUSTOM_DATA, result, n -> {
            n.putUUID(MAKER, creator);
            n.putString(KIND, BuiltInRegistries.ITEM.getKey(result.getItem()).toString());
        });
        return result;
    }
    /** An occupied station alone is not authorship: only the actual reagent loaded by this NPC counts. */
    public static void loaded(Resident alchemist, BrewingStandBlockEntity stand, ItemStack reagent) {
        BREW.put(stand, new Reagent(alchemist.getUUID(), new WeakReference<>(reagent)));
    }
    private static final String PENDING = "bmfstown:work_reagent";
    public static void saveBatch(BrewingStandBlockEntity stand, net.minecraft.nbt.CompoundTag dest,
                                 net.minecraft.core.HolderLookup.Provider registries) {
        var fact = BREW.get(stand); var live = stand.getItem(3);
        if (fact==null || live.isEmpty() || live != fact.stack.get() || live.getCount()!=1) return;
        var proof = new net.minecraft.nbt.CompoundTag();
        proof.putUUID("Maker",fact.maker); proof.put("Ingredient",live.save(registries));
        dest.put(PENDING,proof);
    }
    public static void loadBatch(BrewingStandBlockEntity stand, net.minecraft.nbt.CompoundTag src,
                                 net.minecraft.core.HolderLookup.Provider registries) {
        BREW.remove(stand);
        var proof=src.getCompound(PENDING); var live=stand.getItem(3);
        if (!proof.hasUUID("Maker") || live.isEmpty() || live.getCount()!=1
                || !live.save(registries).equals(proof.get("Ingredient"))) return;
        BREW.put(stand,new Reagent(proof.getUUID("Maker"),new WeakReference<>(live)));
    }
    public static ItemStack brewed(ServerLevel level, BrewingStandBlockEntity stand, ItemStack reagent,
                                  ItemStack old, ItemStack fresh) {
        if (fresh == old || ItemStack.isSameItemSameComponents(old, fresh)) return fresh;
        // Third-party brewing can copy unrelated item data. The old author is not proof for a new formula.
        var tag = fresh.get(DataComponents.CUSTOM_DATA);
        if (tag != null && (tag.contains(MAKER) || tag.contains(PROCESSOR))) CustomData.update(DataComponents.CUSTOM_DATA,
                fresh, n -> { n.remove(MAKER); n.remove(KIND); n.remove(PROCESSOR); n.remove(PROCESSOR_KIND); });
        var fact = BREW.get(stand);
        if (fact != null && fact.stack.get() == reagent && reagent.getCount()==1) label(fact.maker, fresh);
        return fresh;
    }
    public static void served(Resident server, LivingEntity guest, ItemStack hand) {
        if (guest != server && !hand.isEmpty() && guest.getMainHandItem() == hand)
            SERVED.put(guest, new Receipt(server.getUUID(), new WeakReference<>(hand),hand.getCount()));
    }
    /** A matching item name is not a delivery trail. Inventory copies, mixes and reloads lose the receipt. */
    public static boolean sameServing(LivingEntity guest, ItemStack actual) {
        var receipt = SERVED.get(guest);
        return receipt != null && receipt.hand.get() == actual && !actual.isEmpty() && actual.getCount() == receipt.count;
    }
    public static UUID servedBy(LivingEntity guest, ItemStack actual) {
        boolean matches = sameServing(guest, actual);
        var receipt = SERVED.remove(guest);
        return matches ? receipt.server : null;
    }
    public static boolean observe(LivingEntity user, ItemStack visible) {
        return observe(user,visible,Use.HOLD);
    }
    public static boolean observe(LivingEntity user,ItemStack visible, Use use) {
        if (!(user.level() instanceof ServerLevel level) || !subject(user) || visible.isEmpty()
                || !visible.has(DataComponents.CUSTOM_DATA)) return false;
        UUID id = maker(visible);
        boolean seen = id != null && level.getEntity(id) instanceof Resident author
                && acknowledge(author,user,EventType.WORK_RECOGNIZED,visible,use);
        UUID contributor=processor(visible);
        if (contributor != null && !contributor.equals(id) && level.getEntity(contributor) instanceof Resident smith)
            seen |= acknowledge(smith,user,EventType.WORK_REFINED_RECOGNIZED,visible,use);
        return seen;
    }
    public static boolean subject(LivingEntity user) {
        return user.isAlive() && (user instanceof Resident || user instanceof ServerPlayer p && !p.isSpectator());
    }
    public static void batchUse(LivingEntity user, ProfessionType profession, UUID server) {
        if (!(user.level() instanceof ServerLevel level) || !subject(user)) return;
        if (server != null && level.getEntity(server) instanceof Resident known && acknowledge(known,user,EventType.WORK_NOTICED,ItemStack.EMPTY,Use.USE)) return;
        double r = Config.AXIS_GEAR_RANGE.get();
        level.getEntitiesOfClass(Resident.class,user.getBoundingBox().inflate(r),
                e -> e.getProfession() == profession && eligible(e,user)).stream()
                .min(java.util.Comparator.comparingDouble(e -> e.distanceToSqr(user)))
                .ifPresent(e -> acknowledge(e,user,EventType.WORK_NOTICED,ItemStack.EMPTY,Use.USE));
    }
    static boolean eligible(Resident author, LivingEntity user) {
        double range = Config.AXIS_GEAR_RANGE.get();
        return author != user && author.level() == user.level() && author.isAlive() && !author.isSleeping()
                && author.getTarget() == null && !user.isInvisible()
                && author.distanceToSqr(user) <= range*range && author.hasLineOfSight(user)
                && author.getLookAngle().dot(user.getEyePosition().subtract(author.getEyePosition())) >= 0;
    }
    @Occurrence("workmanship.observed_use")
    static boolean acknowledge(Resident author, LivingEntity user, EventType type, ItemStack item, Use use) {
        if (!eligible(author,user) || !(author.level() instanceof ServerLevel level)) return false;
        long now = level.getGameTime();
        var tag = author.getPersistentData();
        // Generic professional interest cannot spend the reward for witnessing one's own work.
        String retry = type == EventType.WORK_NOTICED ? RETRY + "_generic" : RETRY;
        if (now < tag.getLong(retry)) return false;
        tag.putLong(retry, now+200);
        int expression = author.getStatus().axis(author,level,PersonalityAxis.EXPRESSION);
        double chance = PersonalityFormulas.replyChance(expression);
        if (user instanceof Resident peer && FamiliarFaces.rank(level,author,peer)>0) chance = Math.min(1,chance+.10);
        if (type == EventType.WORK_NOTICED) {
            if (author.getRandom().nextDouble() >= chance || !Events.happen(author,level,EventType.WORK_NOTICED)) return false;
        } else {
            var consumer = user.getName().copy().setStyle(net.minecraft.network.chat.Style.EMPTY);
            var product = item.getHoverName().copy().setStyle(net.minecraft.network.chat.Style.EMPTY);
            String role = type == EventType.WORK_RECOGNIZED ? "maker" : "processor";
            var description=net.minecraft.network.chat.Component.translatable("mood.bmfstown.detail.work_" + role
                    + "_" + use.name().toLowerCase(java.util.Locale.ROOT),consumer,product);
            var args=new Events.Args(null,com.bmf.bmfstown.entity.domain.ThoughtText.label(description),
                    null,null,null,null,java.util.List.of(consumer,product));
            final EventType reaction = type == EventType.WORK_RECOGNIZED ? EventType.WORK_RECOGNIZED : EventType.WORK_REFINED_RECOGNIZED;
            if (!Events.happenWith(author,level,reaction,null,args)) return false;
        }
        author.getLookControl().setLookAt(user,25,25);
        return true;
    }
}
