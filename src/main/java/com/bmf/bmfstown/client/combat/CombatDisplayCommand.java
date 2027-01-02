package com.bmf.bmfstown.client.combat;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.config.RaidHudConfig;
import com.bmf.bmfstown.config.RaidHudConfig.BloodMode;
import com.mojang.brigadier.arguments.BoolArgumentType;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import java.util.Locale;

/** Local settings; never send any command or setting to other players. */
@EventBusSubscriber(modid=BmfTown.MOD_ID,value=Dist.CLIENT)
public final class CombatDisplayCommand {
    private CombatDisplayCommand(){}
    @SubscribeEvent public static void register(RegisterClientCommandsEvent e){
        var root=Commands.literal("bmfvisual");
        var blood=Commands.literal("blood").executes(ctx->{ctx.getSource().sendSuccess(CombatDisplayCommand::message,false);return 1;});
        for(var mode:BloodMode.values())blood.then(Commands.literal(mode.name().toLowerCase(Locale.ROOT)).executes(ctx->{
            set(mode);ctx.getSource().sendSuccess(CombatDisplayCommand::message,false);return 1;
        }));
        blood.then(Commands.argument("enabled",BoolArgumentType.bool()).executes(ctx->{
            set(BoolArgumentType.getBool(ctx,"enabled")?BloodMode.FULL:BloodMode.OFF);
            ctx.getSource().sendSuccess(CombatDisplayCommand::message,false);return 1;
        }));
        root.then(blood).then(Commands.literal("decals").then(Commands.argument("enabled",BoolArgumentType.bool()).executes(ctx->{
            boolean yes=BoolArgumentType.getBool(ctx,"enabled");
            RaidHudConfig.DECALS.set(yes); RaidHudConfig.DECALS.save();
            ctx.getSource().sendSuccess(()->Component.translatableWithFallback("bmfstown.combat.local_decals","Ground stains on this device: %s",yes?CommonComponents.OPTION_ON:CommonComponents.OPTION_OFF),false);return 1;
        })));
        e.getDispatcher().register(root);
    }
    private static void set(BloodMode m){
        RaidHudConfig.BLOOD.set(m!=BloodMode.OFF);RaidHudConfig.BLOOD_MODE.set(m);RaidHudConfig.BLOOD_MODE.save();
        if(m==BloodMode.OFF)CombatBlood.clear();
    }
    private static Component message(){
        String key=RaidHudConfig.bloodMode().name().toLowerCase(Locale.ROOT);
        return Component.translatableWithFallback("bmfstown.combat.local_blood","Combat blood on this device: %s",Component.translatableWithFallback("bmfstown.combat.blood."+key,key));
    }
}