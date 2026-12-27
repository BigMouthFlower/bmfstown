package com.bmf.bmfstown.town;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

import java.util.List;
import java.util.UUID;

/** 只扩充外镇存档的新子树。不重写出访单格式，不用枚举序号表示历史类型。 */
final class ForeignWorldStorage {
    private ForeignWorldStorage() {}

    private static final com.google.gson.Gson JSON = new com.google.gson.Gson();

    private static java.util.List<ForeignHabitat.Point> samples(CompoundTag row) {
        if (!row.contains("TerrainSamples")) return java.util.List.of();
        try {
            var points = JSON.fromJson(row.getString("TerrainSamples"), ForeignHabitat.Point[].class);
            if (points == null || points.length > 5) return java.util.List.of();
            for (var point : points)
                if (point == null || point.biome() == null || point.resources() == null || point.monsters() == null
                        || point.resources().stream().anyMatch(java.util.Objects::isNull)
                        || point.monsters().stream().anyMatch(java.util.Objects::isNull)) return java.util.List.of();
            return java.util.List.of(points);
        } catch (com.google.gson.JsonParseException malformed) {
            return java.util.List.of();
        }
    }

    static CompoundTag write(ForeignWorld world) {
        var root = new CompoundTag();
        root.putLong("Anchor", world.anchor);
        root.putLong("SeasonDay", world.seasonDay);
        if (world.whiteSeedYears != 0) root.putInt("WhiteSeedYears", world.whiteSeedYears);
        world.chronicle.write(root);
        root.putInt("NextHost", world.hostCursor);
        root.putInt("NextTown", world.townCursor);
        ListTag places = new ListTag();
        for (var p : world.places.values()) {
            var row = new CompoundTag();
            row.putUUID("Id", p.id);
            row.putString("Dimension", p.geo.dimension());
            row.putInt("X", p.geo.x());
            row.putInt("Z", p.geo.z());
            if (!p.geo.samples().isEmpty()) row.putString("TerrainSamples", JSON.toJson(p.geo.samples()));
            row.put("Biomes", strings(p.geo.biomes()));
            row.put("Products", strings(p.geo.products()));
            row.putLong("Founded", p.founded);
            row.putInt("Scale", p.scale);
            row.putInt("Population", p.population);
            row.putDouble("PopulationFraction", p.populationCarry);
            row.putBoolean("HostileOrigin", p.hostile);
            row.putInt("SeasonalCapacity", p.seasonalCapacity);
            row.putLong("LeaderMonth", p.leaderMonth);
            row.putLong("RecruitmentMonth", p.recruitmentMonth);
            if (p.expeditionToken != null) row.putUUID("Expedition", p.expeditionToken);
            if (p.expeditionPerson != null) row.putUUID("ExpeditionPerson", p.expeditionPerson);
            if (p.expeditionEntity != null) row.putUUID("ExpeditionEntity", p.expeditionEntity);
            row.putLong("Month", p.month);
            row.putBoolean("Fallen", p.fallen);
            row.putBoolean("Exiled", p.exiled);
            row.putLong("FallenDay", p.fallenDay);
            row.putString("LeaderName", p.leaderName);
            if(p.leaderOrigin!=null)row.putUUID("LeaderOrigin", p.leaderOrigin);else row.putBoolean("UnknownLeaderOrigin",true);
            row.putBoolean("Settled", p.settled);
            places.add(row);
        }
        root.put("Places", places);
        var returning = new ListTag();
        world.returning.forEach((entity, r) -> {
            var row = new CompoundTag();
            row.putUUID("Entity", entity); row.putUUID("Host", r.host()); row.putUUID("Battle", r.battle());
            row.putUUID("Faction", r.contract().faction()); row.putUUID("Token", r.contract().token());
            if (r.contract().person() != null) row.putUUID("Person", r.contract().person());
            row.putBoolean("Fleeing", r.fleeing()); returning.add(row);
        });
        root.put("ReturningEnvoys", returning);
        ListTag people = new ListTag();
        for (var p : world.people.values()) {
            var row = new CompoundTag();
            row.putUUID("Id", p.id);
            if(p.origin!=null)row.putUUID("Origin", p.origin);else row.putBoolean("UnknownOrigin",true);
            if(p.rememberedCommon)row.putBoolean("RememberedCommon",true);
            if(p.seekingRefuge){
                row.putBoolean("SeekingRefuge",true);
                if(!p.refugeDimension.isEmpty()){
                    row.putString("RefugeDimension",p.refugeDimension);row.putInt("RefugeX",p.refugeX);row.putInt("RefugeZ",p.refugeZ);
                }
            }
            if (p.home != null) row.putUUID("Home", p.home);
            row.putString("Name", p.name);
            row.put("Archive", p.archive.copy());
            row.putLong("LastMonth", p.lastMonth);
            people.add(row);
        }
        root.put("People", people);
        ListTag relations = new ListTag();
        world.relations.forEach((key, score) -> {
            var row = new CompoundTag();
            row.putUUID("A", key.a());
            row.putUUID("B", key.b());
            row.putInt("Score", score);
            relations.add(row);
        });
        root.put("Relations", relations);
        ListTag hosts = new ListTag();
        world.localNames.forEach((id, name) -> {
            var row = new CompoundTag();
            row.putUUID("Id", id);
            row.putString("Name", name);
            hosts.add(row);
        });
        root.put("Hosts", hosts);
        ListTag seen = new ListTag();
        world.discovered.forEach((pair, day) -> {
            var row = new CompoundTag();
            row.putUUID("Town", pair.townId());
            row.putUUID("Faction", pair.factionId());
            row.putLong("Day", day);
            seen.add(row);
        });
        root.put("Discovered", seen);
        ListTag discoveryClock = new ListTag();
        world.hostFirstDay.forEach((id, day) -> {
            var row = new CompoundTag();
            row.putUUID("Host", id);
            row.putLong("Day", day);
            row.putLong("LastMonth", world.hostRevealMonth.getOrDefault(id, 0L));
            discoveryClock.add(row);
        });
        root.put("DiscoveryClock", discoveryClock);
        root.put("NativeDeaths", strings(world.nativeDeaths.stream().map(UUID::toString).toList()));
        world.history.save(root);
        world.intelligence.save(root);
        return root;
    }

    static void read(ForeignWorld world, CompoundTag root) {
        world.chronicle.read(root);
        world.whiteSeedYears = root.contains("WhiteSeedYears") ? root.getInt("WhiteSeedYears") : 0;
        if (world.whiteSeedYears <= 0 && world.chronicle.years > 0) {
            world.whiteSeedYears = world.chronicle.years;
        }
        world.seasonDay = root.contains("SeasonDay") ? root.getLong("SeasonDay") : Long.MIN_VALUE;
        world.anchor = root.contains("Anchor") ? root.getLong("Anchor") : Long.MIN_VALUE;
        world.hostCursor = root.getInt("NextHost");
        world.townCursor = root.getInt("NextTown");
        for (Tag raw : root.getList("ReturningEnvoys", Tag.TAG_COMPOUND)) {
            var row = (CompoundTag) raw;
            if (row.hasUUID("Entity") && row.hasUUID("Host") && row.hasUUID("Battle") && row.hasUUID("Faction") && row.hasUUID("Token"))
                world.returning.put(row.getUUID("Entity"), new ForeignWorld.Returning(row.getUUID("Host"), row.getUUID("Battle"),
                        new ForeignWorld.Expedition(row.getUUID("Faction"), ForeignHistory.uuid(row, "Person"), row.getUUID("Token"), null),
                        row.getBoolean("Fleeing")));
        }
        for (Tag raw : root.getList("Places", Tag.TAG_COMPOUND)) {
            CompoundTag row = (CompoundTag) raw;
            if (!row.hasUUID("Id") || row.getString("Dimension").isBlank()) continue;
            var geo = new ForeignGeography(row.getString("Dimension"), row.getInt("X"), row.getInt("Z"),
                    strings(row, "Biomes"), strings(row, "Products"), samples(row));
            var p = new ForeignWorld.Place(row.getUUID("Id"), geo, row.getLong("Founded"),
                    Math.clamp(row.getInt("Scale"), 0, 2), row.getInt("Population"), row.getLong("Month"));
            double carry = row.getDouble("PopulationFraction");
            p.populationCarry = Double.isFinite(carry) ? Math.clamp(carry, 0d, Math.nextDown(1d)) : 0;
            p.hostile = row.getBoolean("HostileOrigin");
            p.seasonalCapacity = row.getInt("SeasonalCapacity");
            // 旧版只保存待结算标志。已计入的人口不回滚，仅从上一个季界恢复未支付的季节。
            if (row.getBoolean("SeasonPending") && !root.contains("SeasonDay") && world.anchor != Long.MIN_VALUE) {
                long edge = world.anchor + Math.floorDiv(p.founded + p.month * ForeignWorld.MONTH - world.anchor,
                        ForeignWorld.SEASON) * ForeignWorld.SEASON - ForeignWorld.SEASON;
                world.seasonDay = world.seasonDay == Long.MIN_VALUE ? edge : Math.min(world.seasonDay, edge);
            }
            p.leaderMonth = row.contains("LeaderMonth", Tag.TAG_LONG) ? row.getLong("LeaderMonth") : p.month;
            p.recruitmentMonth = row.contains("RecruitmentMonth", Tag.TAG_LONG) ? row.getLong("RecruitmentMonth") : p.month;
            p.expeditionToken = ForeignHistory.uuid(row, "Expedition");
            if (p.expeditionToken != null) {
                p.expeditionPerson = ForeignHistory.uuid(row, "ExpeditionPerson");
                p.expeditionEntity = ForeignHistory.uuid(row, "ExpeditionEntity");
            }
            p.fallen = row.getBoolean("Fallen");
            p.exiled = row.getBoolean("Exiled");
            p.fallenDay = row.contains("FallenDay") ? row.getLong("FallenDay") : Long.MIN_VALUE;
            p.leaderName = row.getString("LeaderName");
            if (row.hasUUID("LeaderOrigin")) p.leaderOrigin = row.getUUID("LeaderOrigin");
            else if(row.getBoolean("UnknownLeaderOrigin"))p.leaderOrigin=null;
            p.settled = row.getBoolean("Settled");
            world.places.put(p.id, p);
        }
        for (Tag raw : root.getList("People", Tag.TAG_COMPOUND)) {
            CompoundTag row = (CompoundTag) raw;
            if (!row.hasUUID("Id") || (!row.hasUUID("Origin") && !row.getBoolean("UnknownOrigin"))) continue;
            UUID id = row.getUUID("Id");
            // 旧档的 Activity 只是随机产物；忽略它，原籍、现居地和完整人物档案照常恢复。
            var p = new ForeignWorld.Person(id, ForeignHistory.uuid(row,"Origin"), row.getString("Name"),
                    row.getCompound("Archive").copy(), ForeignHistory.uuid(row, "Home"));
            p.rememberedCommon=row.getBoolean("RememberedCommon");
            p.seekingRefuge=row.getBoolean("SeekingRefuge");
            if(p.seekingRefuge){p.refugeDimension=row.getString("RefugeDimension");p.refugeX=row.getInt("RefugeX");p.refugeZ=row.getInt("RefugeZ");}
            var home = world.places.get(p.home);
            p.lastMonth = row.contains("LastMonth", Tag.TAG_LONG) ? row.getLong("LastMonth")
                    : home == null ? Long.MIN_VALUE : home.month;
            world.people.put(id, p);
        }
        for (Tag raw : root.getList("Relations", Tag.TAG_COMPOUND)) {
            CompoundTag row = (CompoundTag) raw;
            if (!row.hasUUID("A") || !row.hasUUID("B")) continue;
            world.relations.put(ForeignWorld.Pair.of(row.getUUID("A"), row.getUUID("B")),
                    Math.clamp(row.getInt("Score"), -100, 100));
        }
        for (Tag raw : root.getList("Hosts", Tag.TAG_COMPOUND)) {
            CompoundTag row = (CompoundTag) raw;
            if (row.hasUUID("Id")) world.localNames.put(row.getUUID("Id"), row.getString("Name"));
        }
        for (Tag raw : root.getList("Discovered", Tag.TAG_COMPOUND)) {
            var row = (CompoundTag) raw;
            if (row.hasUUID("Town") && row.hasUUID("Faction"))
                world.discovered.put(new ForeignVisitsData.Route(row.getUUID("Faction"), row.getUUID("Town")), row.getLong("Day"));
        }
        for (Tag raw : root.getList("DiscoveryClock", Tag.TAG_COMPOUND)) {
            var row = (CompoundTag) raw;
            if (!row.hasUUID("Host")) continue;
            var id = row.getUUID("Host");
            world.hostFirstDay.put(id, row.getLong("Day"));
            world.hostRevealMonth.put(id, row.getLong("LastMonth"));
        }
        for (String raw : strings(root, "NativeDeaths")) {
            try { world.nativeDeaths.add(UUID.fromString(raw)); }
            catch (IllegalArgumentException ignored) { /* invalid imported ID cannot represent a death */ }
        }
        world.history.load(root);
        world.intelligence.read(root, world);
    }

    private static ListTag strings(List<String> list) {
        ListTag rows = new ListTag();
        list.forEach(s -> rows.add(StringTag.valueOf(s)));
        return rows;
    }

    private static List<String> strings(CompoundTag row, String key) {
        return row.getList(key, Tag.TAG_STRING).stream().map(Tag::getAsString).toList();
    }
}
