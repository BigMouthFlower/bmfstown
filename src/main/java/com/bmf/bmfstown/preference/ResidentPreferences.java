package com.bmf.bmfstown.preference;

import com.bmf.bmfstown.event.Occurrence;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.domain.*;
import com.bmf.bmfstown.entity.profile.BlockMaterial;
import com.bmf.bmfstown.entity.profile.MobPref;
import com.bmf.bmfstown.entity.profile.PersonalityAxis;
import com.bmf.bmfstown.entity.profile.PersonalityFormulas;
import com.bmf.bmfstown.entity.profile.PrefAnimal;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import com.bmf.bmfstown.entity.profile.TraitType;
import com.bmf.bmfstown.preference.food.FoodPreferenceIndex;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;

import java.util.*;

/** Joins shared source indexes with one resident’s durable choices and derived corrections. */
public final class ResidentPreferences {
    private static final List<PreferenceState.Modifier> EGGMAN_LIKES = List.of(SpecialPreferences.EGGS.id(),
            "bmfstown:color/minecraft/white", "bmfstown:color/minecraft/yellow").stream()
            .map(id -> new PreferenceState.Modifier(id, PreferenceState.Modifier.Mode.LIKE, "eggman")).toList();
    private static final Map<String, String> CATEGORIES = categories();
    private final PreferenceState state;
    private Map<String, PreferenceState.Effective> effective = Map.of();
    private List<PreferenceView> views = List.of();
    private Object cachedContent;
    private FoodPreferenceIndex cachedFood;
    private TraitType cachedTrait;
    private boolean cachedCowardly;
    private Map<String, Boolean> cachedBase = Map.of();

    public ResidentPreferences(PreferenceState state) {
        this.state = state;
    }

    private static Map<String, String> categories() {
        var map = new HashMap<String, String>();
        for (var group : PreferenceState.GROUPS) map.put(group.pool(), group.category());
        map.put(SocialPreferences.CATEGORY, SocialPreferences.CATEGORY);
        return Map.copyOf(map);
    }

    public static String category(String id) {
        if (id == null) return "";
        if (SpecialPreferences.known(id)) return "special";
        if (id.startsWith("bmfstown:food/")) return "food";
        int slash = id.indexOf('/');
        return slash <= 9 ? "" : CATEGORIES.getOrDefault(id.substring(9, slash), "");
    }

    public void refresh(Resident resident, ServerLevel level) {
        var foods = FoodPreferenceIndex.get(level);
        var content = PreferenceContent.candidates(level);
        boolean cowardly = resident.axisValue(PersonalityAxis.COURAGE) < PersonalityFormulas.COURAGE_SPLIT_LINE;
        if (!state.initialized()) {
            var pools = new HashMap<String, Collection<String>>(content);
            for (var group : PreferenceState.GROUPS) {
                if (group.category().equals("food")) pools.put(group.pool(), foods.candidates(group.pool()));
            }
            state.initialize(pools, resident.getRandom(), cowardly, migrate(state.legacy(), cowardly), state.fromOld());
        }

        var trait = resident.getTraitState().trait();
        if (cachedContent == content && cachedFood == foods && cachedTrait == trait && cachedCowardly == cowardly && cachedBase.equals(state.base())) return;
        // 仅首次生成或状态有变时核对，旧版 Version=1 也能补足；日常缓存命中无额外扫描。
        state.ensureAppreciation(resident.getRandom());
        var modifiers = trait == TraitType.EGGMAN
                ? EGGMAN_LIKES
                : List.<PreferenceState.Modifier>of();
        var resolved = new LinkedHashMap<String, PreferenceState.Effective>();
        var display = new ArrayList<PreferenceView>();
        state.resolve(modifiers).forEach((id, pref) -> {
            if (cowardly && id.equals(PreferenceContent.professionMatch(ProfessionType.WARRIOR))) return;
            String category = category(id);
            // 欣赏与社交方式不产生“讨厌”；无效/撤销的方向也不改写基础层。
            if (SocialPreferences.CATEGORY.equals(category) && !pref.liked()) return;
            var name = category.equals("food") ? foods.label(id) : PreferenceContent.name(level, id);
            if (category.isEmpty() || (category.equals("food") ? !foods.known(id) : !PreferenceContent.known(level, id))) return;
            resolved.put(id, pref);
            display.add(new PreferenceView(id, category, pref.liked(), pref.source(), name));
        });
        this.effective = Collections.unmodifiableMap(resolved);
        this.views = List.copyOf(display);
        this.cachedBase = Map.copyOf(state.base());
        this.cachedFood = foods;
        this.cachedContent = content;
        this.cachedTrait = trait;
        this.cachedCowardly = cowardly;
    }

    public List<PreferenceView> views() { return views; }

    public boolean dislikes(String id) {
        var hit = effective.get(id);
        return hit != null && !hit.liked();
    }

    public boolean likesAny(Set<String> ids) {
        for (String id : ids) {
            var hit = effective.get(id);
            if (hit != null && hit.liked()) return true;
        }
        return false;
    }

    private static long today(ServerLevel level) {
        return Math.floorDiv(level.getDayTime(), 24000L);
    }

    public Set<String> pending(ServerLevel level, String category) {
        var pending = new LinkedHashSet<String>();
        long day = today(level);
        if (category.equals("food") && !state.pendingFood(day)) return Set.of();
        effective.forEach((id, ignored) -> {
            if (category(id).equals(category) && state.pending(day, id)) pending.add(id);
        });
        return pending;
    }

    @Occurrence(value="preference.meal", topic="nutrition.meal")
    public void noteMeal(Resident resident, ServerLevel level, Set<String> ids, ItemStack eaten) {
        if (eaten != null && !eaten.isEmpty()) PreferenceMasquerade.reveal(resident, level, ids);
        long day = today(level);
        if (!state.pendingFood(day)) return;
        // An already observed cross-domain definition cannot earn twice through a second channel.
        // Independent ordinary matches can still use the unclaimed common food allowance.
        boolean ordinary=false;
        String cause = null;
        var specials=new ArrayList<String>();
        for(String id:ids) {
            var hit=effective.get(id);
            if(hit==null || !hit.liked())continue;
            if(SpecialPreferences.known(id)){if(state.pending(day,id))specials.add(id);}
            else if (category(id).equals("food")) {
                ordinary = true;
                // 多项命中仍只留一条；具体菜品优先于原料或类别，集合顺序不影响文字。
                if (cause == null || (id.startsWith("bmfstown:food/item/") && !cause.startsWith("bmfstown:food/item/"))
                        || (id.startsWith("bmfstown:food/item/") == cause.startsWith("bmfstown:food/item/")
                            && id.compareTo(cause) < 0)) cause = id;
            }
        }
        if (ordinary || !specials.isEmpty()) {
            state.markFood(day);
            specials.forEach(id -> state.mark(day,id));
            if (eaten == null || eaten.isEmpty()) {
                Events.happen(resident, level, EventType.ATE_FAVORED);
                return;
            }
            String itemId = BuiltInRegistries.ITEM.getKey(eaten.getItem()).toString();
            var reason = ordinary ? (cause.startsWith("bmfstown:food/item/") ? null
                    : FoodPreferenceIndex.get(level).label(cause)) : PreferenceContent.name(level, specials.getFirst());
            Events.happenWith(resident, level, EventType.ATE_FAVORED, null,
                    new Events.Args(null, ThoughtText.meal(eaten, reason), null,
                            eaten.getHoverName(), itemId));
        }
    }

    @Occurrence("preference.match")
    public void note(Resident resident, ServerLevel level, String id) {
        if (id == null || category(id).equals("food") || SocialPreferences.CATEGORY.equals(category(id))) return;
        var hit = effective.get(id);
        long day = today(level);
        if (hit == null || (hit.liked() && id.startsWith("bmfstown:animal/"))) return;
        PreferenceMasquerade.reveal(resident, level, Set.of(id));
        if (!state.pending(day, id)) return;
        // Reserve before dispatch to keep event re-entry from awarding the same preference twice.
        state.mark(day, id);
        final EventType event = !hit.liked() ? EventType.PREFERENCE_DISLIKED
                : id.startsWith("bmfstown:biome/") ? EventType.BIOME_LIKED : EventType.PREFERENCE_LIKED;
        // 命中的是偏好定义（如橙色），不是某个具体物件或位置。
        // Visual variety only: no extra mood penalty, gameplay RNG draw or per-tick polling.
        boolean happened = Events.happen(resident, level, event, null,
                ThoughtText.preference(id, PreferenceContent.name(level, id)));
        if (happened) {
            int sample = resident.getUUID().hashCode() ^ id.hashCode() ^ Long.hashCode(day);
            if (event == EventType.PREFERENCE_DISLIKED && (sample & 1) == 0)
                com.bmf.bmfstown.entity.LifeEmote.DISPLEASED.show(resident);
            else if (event == EventType.PREFERENCE_LIKED && (sample & 3) == 0)
                com.bmf.bmfstown.entity.LifeEmote.ADMIRE.show(resident);
        }
    }

    private static Map<String, Boolean> migrate(CompoundTag tag, boolean cowardly) {
        var out = new LinkedHashMap<String, Boolean>();
        String food = tag.getString("HobbyFood");
        if (food.equals("sweet") || food.equals("meat")) out.put("bmfstown:food/legacy/" + food, true);
        var job = ProfessionType.byName(tag.getString("LikedProfession"));
        if (job.isReal() && (!cowardly || job != ProfessionType.WARRIOR)) {
            out.put(PreferenceContent.professionMatch(job), true);
        }
        var legacyBlocks = tag.getList("LikedBlocks", Tag.TAG_STRING);
        for (int i = 0; i < legacyBlocks.size(); i++) {
            var material = parse(legacyBlocks.getString(i), BlockMaterial.class);
            if (material == null) continue;
            String id = PreferenceContent.legacyMaterial(material);
            if (id != null) out.put(id, true);
        }
        var likedAnimal = parse(tag.getString("LikedAnimal"), PrefAnimal.class);
        if (likedAnimal != null)
            out.put(PreferenceContent.id("animal", BuiltInRegistries.ENTITY_TYPE.getKey(likedAnimal.type())), true);
        var dislikedMob = parse(tag.getString("DislikedMob"), MobPref.class);
        if (dislikedMob != null)
            out.put(PreferenceContent.id("hostile", BuiltInRegistries.ENTITY_TYPE.getKey(dislikedMob.type())), false);
        putLegacy(out, "color", "minecraft", tag.getString("LikedColor"), true);
        putLegacy(out, "weather", "bmfstown", tag.getString("DislikedWeather"), false);
        if (tag.getBoolean("LikesMusic")) out.put("bmfstown:hobby/bmfstown/legacy_music", true);
        return out;
    }

    private static void putLegacy(Map<String, Boolean> out, String group, String namespace, String raw, boolean liked) {
        if (raw.matches("[A-Z_]+")) out.put("bmfstown:" + group + "/" + namespace + "/" + raw.toLowerCase(Locale.ROOT), liked);
    }

    private static String lower(Enum<?> value) { return value.name().toLowerCase(Locale.ROOT); }
    private static <E extends Enum<E>> E parse(String value, Class<E> type) {
        try { return Enum.valueOf(type, value); }
        catch (IllegalArgumentException e) { return null; }
    }
}
