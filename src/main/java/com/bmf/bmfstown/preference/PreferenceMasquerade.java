package com.bmf.bmfstown.preference;

import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.TraitFeedback;
import com.bmf.bmfstown.entity.domain.PreferenceView;
import com.bmf.bmfstown.entity.profile.TraitType;
import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.preference.food.FoodPreferenceIndex;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/** 仅投影面板。真实偏好从不被替换，展示假项从不加入有效偏好或世界感知索引。 */
public final class PreferenceMasquerade {
    private PreferenceMasquerade() {}
    private static final String KEY = "bmfstown:preference_masks_v1";
    private static final String PREFIX = "bmfstown:masked/";
    private static final String MASKED = "masked";

    public static boolean applies(Resident resident) {
        return resident.getTraitState().hasTrait(TraitType.DUPLICITY);
    }

    public static boolean masked(PreferenceView view) {
        return MASKED.equals(view.source());
    }

    public static List<PreferenceView> project(Resident resident, ServerLevel level, List<PreferenceView> actual) {
        if (!applies(resident)) return actual;
        if (!level.getServer().isSameThread() || actual.isEmpty()) return List.of();
        var root = resident.getPersistentData();
        var data = root.getCompound(KEY);
        var trueIds = new java.util.HashSet<>(resident.getPrefs().preferenceState().base().keySet());
        var trueNames = new java.util.HashSet<Component>();
        actual.forEach(v -> { trueIds.add(v.id()); trueNames.add(v.name()); });
        // 同一天气等可能同时抽到喜欢与讨厌，不能向玩家显示两种相反的同名假偏好。
        var shownIds = new java.util.HashSet<String>();
        var shownNames = new java.util.HashSet<Component>();
        var result = new ArrayList<PreferenceView>(actual.size());
        for (var view : actual) {
            var row = data.getCompound(view.id());
            if (row.getBoolean("Revealed")) {
                result.add(view);
                continue;
            }
            if (!row.hasUUID("Slot")) {
                UUID slot = UUID.randomUUID(); // 只暴露独立稳定的行标识，抽签熵不进快照。
                row.putUUID("Slot", slot);
                row.putString("Decoy", decoy(level, view, UUID.randomUUID(), trueIds, trueNames, shownIds, shownNames));
                data.put(view.id(), row);
            }
            String fake = row.getString("Decoy");
            Component name = label(level, view.category(), fake);
            if (name != null && !trueIds.contains(fake) && !trueNames.contains(name)
                    && (shownIds.contains(fake) || shownNames.contains(name))) {
                // 老档仅修正重复占用假对象的后一项，保留行身份和所有已揭晓项。
                fake = decoy(level, view, UUID.randomUUID(), trueIds, trueNames, shownIds, shownNames);
                row.putString("Decoy", fake);
                name = label(level, view.category(), fake);
            }
            if (trueIds.contains(fake) || name == null || trueNames.contains(name)) {
                // 数据包卸载、后来生成偏好或候选池为空时不重新抽，不过滤出真正项。
                name = Component.translatable("gui.bmfstown.resident.preference.masked_unavailable");
            } else {
                shownIds.add(fake);
                shownNames.add(name);
            }
            result.add(new PreferenceView(PREFIX + row.getUUID("Slot"), view.category(), view.liked(), MASKED, name));
        }
        if (!data.isEmpty()) root.put(KEY, data);
        return List.copyOf(result);
    }

    private static String decoy(ServerLevel level, PreferenceView view, UUID slot, Set<String> trueIds,
                                Set<Component> trueNames, Set<String> shownIds, Set<Component> shownNames) {
        var candidates = new TreeSet<String>();
        String id = view.id();
        int slash = id.indexOf('/');
        String group = slash > 0 ? id.substring(id.indexOf(':') + 1, slash) : "";
        switch (group) {
            case "food" -> {
                var foods = FoodPreferenceIndex.get(level);
                for (String pool : FoodPreferenceIndex.GROUPS) {
                    var entries = foods.candidates(pool);
                    if (entries.contains(id)) candidates.addAll(entries);
                }
            }
            case "social" -> {
                if (SocialPreferences.isAppreciation(id)) candidates.addAll(SocialPreferences.APPRECIATIONS);
            }
            default -> candidates.addAll(PreferenceContent.candidates(level).getOrDefault(group, Set.of()));
        }
        candidates.removeIf(k -> {
            if (trueIds.contains(k) || shownIds.contains(k)) return true;
            var name = label(level, view.category(), k);
            return name == null || trueNames.contains(name) || shownNames.contains(name);
        });
        if (candidates.isEmpty()) return "";
        var list = List.copyOf(candidates);
        return list.get(Math.floorMod(slot.hashCode(), list.size()));
    }

    private static Component label(ServerLevel level, String category, String id) {
        if (id.isEmpty()) return null;
        if ("food".equals(category)) {
            var foods = FoodPreferenceIndex.get(level);
            return foods.known(id) ? foods.label(id) : null;
        }
        return PreferenceContent.known(level, id) ? PreferenceContent.name(level, id) : null;
    }

    /** 已完成真实偏好接触的领域调用。没有玩家在附近也确认为全服通用的一次揭晓。 */
    @Occurrence(value = "trait.duplicity.revealed", topic = "trait")
    public static int reveal(Resident resident, ServerLevel level, Set<String> observed) {
        if (!applies(resident) || resident.level() != level || !resident.isAlive() || resident.isRemoved()
                || !level.getServer().isSameThread() || observed.isEmpty()) return 0;
        var root = resident.getPersistentData();
        var data = root.getCompound(KEY);
        int reveals = 0;
        for (var view : resident.effectivePreferenceViews()) {
            if (!observed.contains(view.id())) continue;
            var row = data.getCompound(view.id());
            if (row.getBoolean("Revealed")) continue;
            row.putBoolean("Revealed", true);
            data.put(view.id(), row);
            reveals++;
        }
        if (reveals > 0) {
            root.put(KEY, data);
            resident.syncClient();
            TraitFeedback.revealed(level, resident);
        }
        return reveals;
    }
}
