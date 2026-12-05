package com.bmf.bmfstown.mixin;

import com.bmf.bmfstown.ModItems;
import com.bmf.bmfstown.material.MasonMaterials;
import com.bmf.bmfstown.material.MasonStonecutter;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.inventory.StonecutterMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.item.crafting.StonecutterRecipe;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

@Mixin(StonecutterMenu.class)
public abstract class StonecutterMenuMixin implements MasonStonecutter {
    @Shadow @Final private Level level;
    @Shadow @Final private ContainerLevelAccess access;
    @Shadow @Final private DataSlot selectedRecipeIndex;
    @Shadow @Final Slot inputSlot;
    @Shadow @Final Slot resultSlot;
    @Shadow private List<RecipeHolder<StonecutterRecipe>> recipes;

    @Invoker("setupResultSlot")
    protected abstract void bmfstown$setupResultSlot();

    @Unique
    private boolean bmfstown$allowed(int index) {
        ItemStack input = this.inputSlot.getItem();
        if (!(this.level instanceof ServerLevel server) || !input.is(ModItems.MATERIAL_STONE.get())) {
            return true;
        }
        if (index < 0 || index >= this.recipes.size()) {
            return false;
        }
        var recipe = this.recipes.get(index);
        var ingredients = new SingleRecipeInput(input);
        if (server.getRecipeManager().byKey(recipe.id()).orElse(null) != recipe
                || !recipe.value().matches(ingredients, server)) {
            return false;
        }
        ItemStack output = recipe.value().assemble(ingredients, server.registryAccess());
        return this.access.evaluate((level, pos) -> MasonMaterials.canExchange(server, pos, input, output), false);
    }

    @Override
    public boolean bmfstown$canTakeMaterial() {
        return bmfstown$allowed(this.selectedRecipeIndex.get());
    }

    @Override
    public void bmfstown$refreshMaterials(ServerPlayer player) {
        int index = this.selectedRecipeIndex.get();
        if (!this.inputSlot.getItem().is(ModItems.MATERIAL_STONE.get()) || index < 0 || index >= this.recipes.size()) {
            return;
        }
        var recipe = this.recipes.get(index);
        if (player.serverLevel().getRecipeManager().byKey(recipe.id()).orElse(null) != recipe) {
            player.closeContainer();
        } else if (this.resultSlot.hasItem() != bmfstown$allowed(index)) {
            bmfstown$setupResultSlot();
        }
    }

    @Inject(method = "setupResultSlot", at = @At("HEAD"), cancellable = true)
    private void bmfstown$hideLockedResult(CallbackInfo ci) {
        if (!bmfstown$canTakeMaterial()) {
            this.resultSlot.set(ItemStack.EMPTY);
            ((StonecutterMenu) (Object) this).broadcastChanges();
            ci.cancel();
        }
    }

    @Inject(method = "clickMenuButton", at = @At("HEAD"))
    private void bmfstown$explainLockedRecipe(Player player, int index, CallbackInfoReturnable<Boolean> cir) {
        if (player instanceof ServerPlayer && index >= 0 && index < this.recipes.size()
                && !bmfstown$allowed(index)) {
            player.displayClientMessage(Component.translatable("msg.bmfstown.material.locked"), true);
        }
    }

    @Inject(method = "quickMoveStack", at = @At("HEAD"), cancellable = true)
    private void bmfstown$checkEveryQuickMove(Player player, int slot, CallbackInfoReturnable<ItemStack> cir) {
        if (slot != StonecutterMenu.RESULT_SLOT || this.level.isClientSide
                || !this.inputSlot.getItem().is(ModItems.MATERIAL_STONE.get())) {
            return;
        }
        if (!bmfstown$canTakeMaterial()) {
            bmfstown$setupResultSlot();
            cir.setReturnValue(ItemStack.EMPTY);
        } else if (!bmfstown$fitsInInventory(player, this.resultSlot.getItem())) {
            cir.setReturnValue(ItemStack.EMPTY);
        }
    }

    @Unique
    private boolean bmfstown$fitsInInventory(Player player, ItemStack result) {
        int needed = result.getCount();
        for (ItemStack stack : player.getInventory().items) {
            if (stack.isEmpty()) {
                needed -= result.getMaxStackSize();
            } else if (ItemStack.isSameItemSameComponents(stack, result)) {
                needed -= Math.max(0, result.getMaxStackSize() - stack.getCount());
            }
            if (needed <= 0) {
                return true;
            }
        }
        return needed <= 0;
    }
}
