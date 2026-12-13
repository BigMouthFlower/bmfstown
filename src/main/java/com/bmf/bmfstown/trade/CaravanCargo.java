package com.bmf.bmfstown.trade;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 按趟封存的有限货单。到期、死亡和在途身份只认 ForeignVisits，不另计时。 */
final class CaravanCargo extends SavedData {
    static final String KEY = "bmfstown_caravan_cargo";
    static final int EXCHANGE = 1, HELP = 2, PRESENT = 4, ANIMAL = 8;
    static final class Lot {
        final UUID visit, merchant, host;
        final Item logs;
        final BlockPos plaza;
        UUID animal;
        int stock;

        Lot(UUID visit, UUID merchant, UUID host, Item logs, BlockPos plaza) {
            this.visit = visit;
            this.merchant = merchant;
            this.host = host;
            this.logs = logs;
            this.plaza = plaza.immutable();
            stock = EXCHANGE | HELP | PRESENT;
        }

        boolean available(int bit) { return (stock & bit) != 0; }
    }

    record Claim(UUID visit, UUID victim, UUID player, boolean robbery) {}

    final Map<UUID, Lot> lots = new HashMap<>();
    final Set<Claim> claims = new HashSet<>();

    static CaravanCargo get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(
                new Factory<>(CaravanCargo::new, CaravanCargo::load), KEY);
    }

    void consume(Lot lot, int bit) {
        lot.stock &= ~bit;
        setDirty();
    }

    @Override
    public CompoundTag save(CompoundTag root, HolderLookup.Provider registries) {
        ListTag cargo = new ListTag();
        for (Lot lot : lots.values()) {
            CompoundTag row = new CompoundTag();
            row.putUUID("Visit", lot.visit);
            row.putUUID("Merchant", lot.merchant);
            row.putUUID("Host", lot.host);
            row.putString("Logs", BuiltInRegistries.ITEM.getKey(lot.logs).toString());
            row.putLong("Plaza", lot.plaza.asLong());
            row.putInt("Stock", lot.stock);
            if (lot.animal != null) row.putUUID("Animal", lot.animal);
            cargo.add(row);
        }
        root.put("Lots", cargo);
        ListTag seen = new ListTag();
        for (Claim claim : claims) {
            CompoundTag row = new CompoundTag();
            row.putUUID("Visit", claim.visit());
            row.putUUID("Victim", claim.victim());
            row.putUUID("Player", claim.player());
            row.putBoolean("Robbery", claim.robbery());
            seen.add(row);
        }
        root.put("Claims", seen);
        return root;
    }

    static CaravanCargo load(CompoundTag root, HolderLookup.Provider registries) {
        CaravanCargo data = new CaravanCargo();
        for (Tag entry : root.getList("Lots", Tag.TAG_COMPOUND)) {
            CompoundTag row = (CompoundTag) entry;
            if (!row.hasUUID("Visit") || !row.hasUUID("Merchant") || !row.hasUUID("Host")
                    || !row.contains("Plaza", Tag.TAG_LONG)) continue;
            ResourceLocation key = ResourceLocation.tryParse(row.getString("Logs"));
            Item logs = key == null ? Items.AIR : BuiltInRegistries.ITEM.get(key);
            Lot lot = new Lot(row.getUUID("Visit"), row.getUUID("Merchant"), row.getUUID("Host"),
                    logs, BlockPos.of(row.getLong("Plaza")));
            lot.stock = row.getInt("Stock") & (EXCHANGE | HELP | PRESENT | ANIMAL);
            if (!CaravanTrade.validLog(logs)) lot.stock &= ~EXCHANGE;
            if (row.hasUUID("Animal")) lot.animal = row.getUUID("Animal");
            else lot.stock &= ~ANIMAL;
            data.lots.putIfAbsent(lot.visit, lot);
        }
        for (Tag entry : root.getList("Claims", Tag.TAG_COMPOUND)) {
            CompoundTag row = (CompoundTag) entry;
            if (row.hasUUID("Visit") && row.hasUUID("Victim") && row.hasUUID("Player"))
                data.claims.add(new Claim(row.getUUID("Visit"), row.getUUID("Victim"),
                        row.getUUID("Player"), row.getBoolean("Robbery")));
        }
        return data;
    }
}
