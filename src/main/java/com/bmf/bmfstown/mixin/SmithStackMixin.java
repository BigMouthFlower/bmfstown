package com.bmf.bmfstown.mixin;
import com.bmf.bmfstown.smith.SmithGear;
import java.util.function.Consumer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.monster.EnderMan;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ItemStack.class)
public abstract class SmithStackMixin {
    @Unique private ItemStack bmfstown$self(){return (ItemStack)(Object)this;}
    // Implement the stack-level extension defaults, preserving the item's own overrides.
    public boolean makesPiglinsNeutral(LivingEntity wearer){ItemStack s=bmfstown$self();return SmithGear.has(s,"gild")||s.getItem().makesPiglinsNeutral(s,wearer);}
    public boolean canWalkOnPowderedSnow(LivingEntity wearer){ItemStack s=bmfstown$self();return SmithGear.has(s,"leather")||s.getItem().canWalkOnPowderedSnow(s,wearer);}
    public boolean isEnderMask(Player p,EnderMan mob){ItemStack s=bmfstown$self();return SmithGear.maskDown(s)||s.getItem().isEnderMask(s,p,mob);}
    public boolean canElytraFly(LivingEntity entity){ItemStack s=bmfstown$self();ItemStack wing=SmithGear.part(s,"wing",entity.registryAccess());return !wing.isEmpty()?wing.canElytraFly(entity):s.getItem().canElytraFly(s,entity);}
    public boolean elytraFlightTick(LivingEntity entity,int ticks){ItemStack s=bmfstown$self();ItemStack wing=SmithGear.part(s,"wing",entity.registryAccess());if(wing.isEmpty())return s.getItem().elytraFlightTick(s,entity,ticks);
        boolean ok=wing.elytraFlightTick(entity,ticks);if(!entity.level().isClientSide && (ticks+1)%20==0)SmithGear.updateWing(s,wing,entity.registryAccess());return ok;}
    @Inject(method="mineBlock",at=@At(value="INVOKE",target="Lnet/minecraft/world/entity/player/Player;awardStat(Lnet/minecraft/stats/Stat;)V"))
    private void bmfstown$mined(net.minecraft.world.level.Level level,net.minecraft.world.level.block.state.BlockState state,net.minecraft.core.BlockPos pos,Player player,CallbackInfo ci){
        ItemStack s=bmfstown$self();
        if(!level.isClientSide && s.getItem() instanceof DiggerItem && s.getDestroySpeed(state)>1 && state.getDestroySpeed(level,pos)>0)SmithGear.spend(s,"quench");
    }
    @WrapOperation(method="hurtAndBreak(ILnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/LivingEntity;Ljava/util/function/Consumer;)V",
        at=@At(value="INVOKE",target="Lnet/minecraft/world/item/enchantment/EnchantmentHelper;processDurabilityChange(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/item/ItemStack;I)I"))
    private int bmfstown$afterUnbreaking(ServerLevel level,ItemStack s,int amount,Operation<Integer> original){
        int effective=original.call(level,s,amount);
        return effective>0 && SmithGear.spend(s,"temper") ? 0 : effective;
    }
    @Inject(method="hurtAndBreak(ILnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/LivingEntity;Ljava/util/function/Consumer;)V",
        at=@At(value="INVOKE",target="Lnet/minecraft/world/item/ItemStack;shrink(I)V"))
    private void bmfstown$releaseParts(int damage,ServerLevel level,LivingEntity owner,Consumer<Item> callback,CallbackInfo ci){
        if(owner==null)return;
        ItemStack host=bmfstown$self();
        for(String op:SmithGear.PARTS){if(!SmithGear.has(host,op))continue;ItemStack part=SmithGear.detach(host,op,level.registryAccess());
            if(!part.isEmpty()){if(owner instanceof Player p)p.getInventory().placeItemBackInInventory(part);else owner.spawnAtLocation(part);}}
    }
}