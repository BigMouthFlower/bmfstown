package com.bmf.bmfstown.town;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.mixin.PoisonClockAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.EffectCure;
import net.neoforged.neoforge.event.entity.living.MobEffectEvent;

import javax.annotation.Nullable;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Poison still uses the real vanilla status, HUD, tick interval and damage rules. Vanilla merges identical
 * effects without retaining their source, so keep a private clock only while a battle has supplied poison.
 * Separate clocks are not effects: they never deal damage. A pause hides/freezes only that battle's clock.
 */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class RaidPoison {
    public static final String SAVE_KEY = "BmfRaidPoisonSourcesV1";
    private final Map<UUID, MobEffectInstance> raids = new LinkedHashMap<>();
    @Nullable private MobEffectInstance ordinary;

    public interface Carrier {
        @Nullable RaidPoison bmfstown$poisonLedger();
        void bmfstown$poisonLedger(@Nullable RaidPoison value);
        void bmfstown$showPoison(@Nullable MobEffectInstance effect, boolean force);
    }

    @SubscribeEvent
    public static void applied(MobEffectEvent.Added event) {
        var dose = event.getEffectInstance();
        var target = event.getEntity();
        if (!dose.is(MobEffects.POISON) || !(target.level() instanceof ServerLevel)) return;
        var actor = (Carrier) target;
        UUID source = event.getEffectSource() == null ? null
                : HostileEncounters.boundPoison(event.getEffectSource(), target);
        var ledger = actor.bmfstown$poisonLedger();
        if (ledger == null) {
            if (source == null) return; // Untouched vanilla path for ordinary witches and all other poison.
            ledger = new RaidPoison();
            ledger.ordinary = copy(event.getOldEffectInstance());
            actor.bmfstown$poisonLedger(ledger);
        }
        if (source == null) ledger.ordinary = add(ledger.ordinary, dose);
        else ledger.raids.put(source, add(ledger.raids.get(source), dose));
    }

    // Copy the hidden stack/cures as well. Vanilla's public copy constructor intentionally only copies the top.
    @Nullable private static MobEffectInstance copy(@Nullable MobEffectInstance e) {
        return e == null ? null : MobEffectInstance.load((CompoundTag)e.save());
    }
    private static MobEffectInstance add(@Nullable MobEffectInstance old, MobEffectInstance dose) {
        if (old == null) return copy(dose);
        old.update(dose);
        return old;
    }
    @Nullable private static MobEffectInstance advance(@Nullable MobEffectInstance e) {
        if (e == null) return null;
        if (((PoisonClockAccess)(Object)e).bmfstown$agePoison() != 0) return e;
        MobEffectInstance next = ((PoisonClockAccess)(Object)e).bmfstown$nextPoison();
        while (next != null && next.getDuration() == 0) next = ((PoisonClockAccess)(Object) next).bmfstown$nextPoison();
        return next;
    }

    private static boolean stronger(MobEffectInstance next, @Nullable MobEffectInstance prev) {
        if (prev == null || next.getAmplifier() != prev.getAmplifier())
            return prev == null || next.getAmplifier() > prev.getAmplifier();
        return !prev.isInfiniteDuration() && (next.isInfiniteDuration() || next.getDuration() > prev.getDuration());
    }

    /** Called immediately before vanilla ticks its effect map. Only one (ordinary Minecraft) effect ticks. */
    public void beforeTick(LivingEntity target, ServerLevel level) {
        Carrier actor = (Carrier)target;
        MobEffectInstance chosen = ordinary;
        for (Iterator<Map.Entry<UUID, MobEffectInstance>> it = raids.entrySet().iterator(); it.hasNext();) {
            var layer = it.next();
            if (!HostileEncounters.poisonPending(level, layer.getKey())) { it.remove(); continue; }
            if (!HostileEncounters.poisonActive(level, layer.getKey(), target)) continue;
            var dose = layer.getValue();
            if (stronger(dose, chosen)) chosen = dose;
        }
        if (raids.isEmpty()) {
            // Reinstall the actual ordinary stack, including weaker hidden doses and all remaining times.
            actor.bmfstown$showPoison(ordinary, true);
            actor.bmfstown$poisonLedger(null);
            return;
        }
        var current = target.getEffect(MobEffects.POISON);
        if (chosen == null ? current != null : !chosen.equals(current))
            actor.bmfstown$showPoison(chosen == null ? null : new MobEffectInstance(chosen), false);

        // Snapshot chosen above; normal effects continue ageing whether or not they dominate the display.
        ordinary = advance(ordinary);
        for (Iterator<Map.Entry<UUID, MobEffectInstance>> it = raids.entrySet().iterator(); it.hasNext();) {
            var layer = it.next();
            if (!HostileEncounters.poisonActive(level, layer.getKey(), target)) continue;
            var next = advance(layer.getValue());
            if (next == null) it.remove(); else layer.setValue(next);
        }
    }

    public void cure(@Nullable EffectCure cure) {
        if (cure == null || ordinary != null && ordinary.getCures().contains(cure)) ordinary = null;
        raids.values().removeIf(i -> cure == null || i.getCures().contains(cure));
    }

    public CompoundTag save() {
        var root = new CompoundTag();
        if (ordinary != null) root.put("Ordinary", ordinary.save());
        var list = new ListTag();
        raids.forEach((ticket, effect) -> {
            var item = new CompoundTag(); item.putUUID("Ticket", ticket); item.put("Dose", effect.save()); list.add(item);
        });
        root.put("Battles", list);
        return root;
    }

    @Nullable public static RaidPoison read(CompoundTag root) {
        if (!root.contains("Battles", Tag.TAG_LIST)) return null;
        var ledger = new RaidPoison();
        ledger.ordinary = readDose(root, "Ordinary");
        for (Tag raw : root.getList("Battles", Tag.TAG_COMPOUND)) {
            var row = (CompoundTag)raw;
            if (!row.hasUUID("Ticket")) continue;
            var dose = readDose(row,"Dose");
            if (dose != null) ledger.raids.putIfAbsent(row.getUUID("Ticket"),dose);
        }
        return ledger;
    }

    @Nullable private static MobEffectInstance readDose(CompoundTag row, String field) {
        if (!row.contains(field,Tag.TAG_COMPOUND)) return null;
        var dose = MobEffectInstance.load(row.getCompound(field));
        return dose != null && dose.is(MobEffects.POISON) && (dose.isInfiniteDuration() || dose.getDuration() > 0) ? dose : null;
    }
}
