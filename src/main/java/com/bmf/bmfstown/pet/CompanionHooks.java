package com.bmf.bmfstown.pet;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.Resident;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.animal.Fox;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.AnimalTameEvent;
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

/** Platform hooks only; passive wildlife and all player-owned pets keep their vanilla AI. */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class CompanionHooks {
    private CompanionHooks() {}

    private static boolean managed(Animal animal) {
        return !Companions.playerOwned(animal) && Companions.registered(animal);
    }

    @SubscribeEvent
    public static void onJoin(EntityJoinLevelEvent event) {
        if (event.getEntity() instanceof Animal animal && managed(animal)) CompanionGoal.attach(animal);
    }

    @SubscribeEvent
    public static void onResidentTick(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof Resident owner) || !(owner.level() instanceof ServerLevel level)
                || !owner.isAlive()) return;
        if (owner.tickCount != 1 && (owner.tickCount + owner.getId()) % 20 != 0) {
            if (KnightDogs.knight(owner)) {
                var data = CompanionData.get(level);
                var pending = data.knightDogs.get(data.petOf(owner.getUUID()));
                if (pending != null && pending.waiting() && pending.due() == level.getGameTime())
                    KnightDogs.ensure(owner, level);
            }
            return;
        }
        // O(1) lookups, no animal or entity scan. An unread loss can survive both sides unloading.
        CompanionData.get(level).updateHome(owner, null);
        Companions.claim(owner, level);
        KnightDogs.ensure(owner, level);
    }

    @SubscribeEvent
    public static void protectSaddle(net.neoforged.neoforge.event.entity.EntityMountEvent event) {
        if (!event.isMounting() || !(event.getEntityBeingMounted() instanceof net.minecraft.world.entity.animal.Wolf dog)
                || !(dog.level() instanceof ServerLevel level)) return;
        var data = CompanionData.get(level);
        if (data.knightDogs.containsKey(dog.getUUID())
                && (!(event.getEntityMounting() instanceof Resident owner) || KnightDogs.mount(owner) != dog))
            event.setCanceled(true);
    }

    /** GoalSelector may take several ticks to resume after collision pushes the sitter out of the house. */
    @SubscribeEvent
    public static void onPosture(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof Animal pet) || !(pet.level() instanceof ServerLevel level)) return;
        boolean seated = pet instanceof TamableAnimal tame && tame.isInSittingPose()
                || pet instanceof Fox fox && fox.isSitting();
        if (!seated || !managed(pet)) return;
        var home = CompanionData.get(level).lookup(pet.getUUID()).home(level);
        if (home != null && home.contains(pet.blockPosition())) return;
        if (pet instanceof TamableAnimal tame) tame.setInSittingPose(false);
        if (pet instanceof Fox fox) fox.setSitting(false);
    }

    @SubscribeEvent
    public static void onTarget(LivingChangeTargetEvent event) {
        if (event.getEntity() instanceof Animal pet && event.getNewAboutToBeSetTarget() != null
                && managed(pet)) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void onInteract(PlayerInteractEvent.EntityInteract event) {
        if (!(event.getTarget() instanceof Animal pet) || !managed(pet)
                || event.getItemStack().is(Items.NAME_TAG)) return;
        event.setCancellationResult(InteractionResult.FAIL);
        event.setCanceled(true);
        event.getEntity().displayClientMessage(Component.translatable("pet.bmfstown.owned"), true);
    }

    @SubscribeEvent
    public static void onTame(AnimalTameEvent event) {
        if (event.getEntity() instanceof Animal pet && managed(pet)) event.setCanceled(true);
    }
}
