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

import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 按趟封存的有限货单。到期、死亡和在途身份只认 ForeignVisits，不另计时。 */
final class CaravanCargo extends SavedData {
    static final String KEY = "bmfstown_caravan_cargo";
    static final int EXCHANGE = 1, HELP = 2, PRESENT = 4, ANIMAL = 8;
    static final class Offer {
        final Item item;
        final int amount, need;
        final BarterBalance.Category category;
        int remaining;

        Offer(Item item, int amount, BarterBalance.Category category, int need, int remaining) {
            this.item = item;
            this.amount = amount;
            this.category = category;
            this.need = need;
            this.remaining = remaining;
        }
    }

    static final class Lot {
        final UUID visit, merchant, host;
        final List<Offer> offers;
        final BlockPos plaza;
        UUID animal;
        UUID horseOrder;
        UUID horseBuyer;
        boolean reuniteHorse;
        boolean horseSold;
        int stock;
        UUID faction;
        long quotaSeason = Long.MIN_VALUE;

        Lot(UUID visit, UUID merchant, UUID host, List<Offer> offers, BlockPos plaza) {
            this.visit = visit;
            this.merchant = merchant;
            this.host = host;
            this.offers = List.copyOf(offers);
            this.plaza = plaza.immutable();
            stock = HELP | PRESENT;
        }

        boolean quotaBound() { return faction != null && quotaSeason != Long.MIN_VALUE; }

        boolean available(int bit) {
            return bit == EXCHANGE ? offers.stream().anyMatch(o -> o.remaining > 0) : (stock & bit) != 0;
        }

        int displayStock() { return stock | (available(EXCHANGE) ? EXCHANGE : 0); }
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

    void consume(Offer offer) {
        if (offer.remaining <= 0) return;
        offer.remaining--;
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
            ListTag offers = new ListTag();
            for (Offer offer : lot.offers) {
                CompoundTag saved = new CompoundTag();
                saved.putString("Item", BuiltInRegistries.ITEM.getKey(offer.item).toString());
                saved.putString("Category", offer.category.name());
                saved.putInt("Count", offer.amount);
                saved.putInt("Need", offer.need);
                saved.putInt("Remaining", offer.remaining);
                offers.add(saved);
            }
            row.put("Offers", offers);
            row.putLong("Plaza", lot.plaza.asLong());
            row.putInt("Stock", lot.stock);
            if (lot.faction != null) row.putUUID("Faction", lot.faction);
            if (lot.quotaSeason != Long.MIN_VALUE) row.putLong("QuotaSeason", lot.quotaSeason);
            if (lot.animal != null) row.putUUID("Animal", lot.animal);
            if (lot.horseOrder != null) {
                row.putUUID("HorseOrder", lot.horseOrder);
                if (lot.horseBuyer != null) row.putUUID("HorseBuyer", lot.horseBuyer);
                if (lot.reuniteHorse) row.putBoolean("ReuniteHorse", true);
            }
            if (lot.horseSold) row.putBoolean("HorseSold", true);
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
            List<Offer> offers = readOffers(row);
            Lot lot = new Lot(row.getUUID("Visit"), row.getUUID("Merchant"), row.getUUID("Host"),
                    offers, BlockPos.of(row.getLong("Plaza")));
            lot.stock = row.getInt("Stock") & (HELP | PRESENT | ANIMAL);
            if (row.hasUUID("Faction")) lot.faction = row.getUUID("Faction");
            if (row.contains("QuotaSeason", Tag.TAG_LONG)) lot.quotaSeason = row.getLong("QuotaSeason");
            if (row.hasUUID("Animal")) lot.animal = row.getUUID("Animal");
            else lot.stock &= ~ANIMAL;
            lot.horseSold = row.getBoolean("HorseSold");
            if (!lot.horseSold && row.hasUUID("HorseOrder")) {
                lot.horseOrder = row.getUUID("HorseOrder");
                if (row.hasUUID("HorseBuyer")) lot.horseBuyer = row.getUUID("HorseBuyer");
                lot.reuniteHorse = row.getBoolean("ReuniteHorse");
            }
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
    private static List<Offer> readOffers(CompoundTag row) {
        if (!row.contains("Offers")) {
            // Old trips may still be in flight. Preserve the one unspent lot; never refill a sold one.
            Item log = readItem(row.getString("Logs"));
            return (row.getInt("Stock") & EXCHANGE) != 0 && CaravanTrade.validLog(log)
                    ? List.of(new Offer(log, 4, BarterBalance.Category.MINERALS, 10, 1)) : List.of();
        }
        List<Offer> result = new ArrayList<>();
        for (Tag tag : row.getList("Offers", Tag.TAG_COMPOUND)) {
            if (result.size() >= BarterBalance.MAX_OFFERS) break;
            CompoundTag save = (CompoundTag) tag;
            Item item = readItem(save.getString("Item"));
            if (!BarterBalance.validGoods(item)) continue;
            int count = save.getInt("Count");
            int need = save.getInt("Need");
            int remaining = save.getInt("Remaining");
            if (count < 1 || count > 64 || need < 1 || need > BarterBalance.MAX_NEED
                    || remaining < 0 || remaining > BarterBalance.MAX_BATCHES) continue;
            try {
                var category = BarterBalance.Category.valueOf(save.getString("Category"));
                result.add(new Offer(item, count, category, need, remaining));
            } catch (IllegalArgumentException ignored) {
                // Unknown future categories cannot safely be exchanged by this client/server.
            }
        }
        return result;
    }

    private static Item readItem(String id) {
        ResourceLocation key = ResourceLocation.tryParse(id);
        return key == null ? Items.AIR : BuiltInRegistries.ITEM.get(key);
    }

}
