package com.bmf.bmfstown.entity;

import com.bmf.bmfstown.entity.profile.Perks;
import com.bmf.bmfstown.material.MasonMaterials;
import com.bmf.bmfstown.material.MasonRecycling;
import com.bmf.bmfstown.material.MasonRecycling.Rule;
import com.bmf.bmfstown.material.SalvageRecipes;
import com.bmf.bmfstown.town.Town;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 只读规划，实际取料在 Goal 到达每个容器时复核。 */
final class MasonSalvagePlanner {
    static final int BATCH_MAX = 8;
    private static final int MIXED_BOX_LIMIT = 4;
    private static final int MIXED_SLOT_LIMIT = 128;

    record Pick(int slot, ItemStack stack) {}
    record Pickup(BlockPos pos, List<Pick> picks) {}
    record Round(Item output, int count, int inputCount, ItemStack carved) {
        Round(Item output,int count,int inputCount){this(output,count,inputCount,ItemStack.EMPTY);}
    }
    record Plan(List<Pickup> pickups, List<Round> rounds, @Nullable Rule rule, @Nullable String perk) {}
    private record Source(BlockPos pos, List<Pick> picks) {}
    private record Part(BlockPos pos, Pick pick) {}
    private record Choice(List<Part> parts, int size) {}
    private record Step(@Nullable Step previous, Rule rule, int count) {}

    static List<BlockPos> loadedContainers(ServerLevel level, Town town) {
        return town.workshop().containers.stream().map(BlockPos::of)
                .filter(pos -> level.hasChunkAt(pos) && town.contains(pos)).toList();
    }

    static @Nullable net.minecraft.network.chat.Component blockage(ServerLevel level, Resident resident, Town town) {
        ItemStack shortStack = null;
        for (BlockPos pos : loadedContainers(level, town)) {
            if (NavOps.blocked(resident, pos)) {
                continue;
            }
            Container chest = JobKit.containerAt(level, pos);
            if (chest == null) {
                continue;
            }
            for (int slot = 0; slot < chest.getContainerSize(); slot++) {
                ItemStack stack = chest.getItem(slot);
                if (stack.isEmpty() || com.bmf.bmfstown.sculpture.SculptureCraft.marked(stack)) {
                    continue;
                }
                Rule rule = MasonRecycling.ruleOf(stack);
                if (rule == null) {
                    continue;
                }
                if (stack.getCount() < rule.batch()) {
                    int deficit = rule.batch() - stack.getCount();
                    if (shortStack == null || deficit < shortStack.getCount()) {
                        shortStack = stack.copyWithCount(deficit);
                    }
                    continue;
                }
                if (!MasonRecycling.canUse(level, resident, rule)) {
                    String key = missingSpecialtyPerk(resident, rule);
                    if (key != null) {
                        return WorkReasons.reason("perk", net.minecraft.network.chat.Component.translatable(key));
                    }
                }
            }
        }
        if (shortStack != null) {
            return WorkReasons.stockReason(level, resident, WorkReasons.reason("missing",
                    WorkReasons.counted(shortStack.getHoverName(), shortStack.getCount())));
        }
        return WorkReasons.stockReason(level, resident, WorkReasons.reason("missing",
                net.minecraft.network.chat.Component.translatable("work.bmfstown.label.salvage_material")));
    }

    static @Nullable String missingSpecialtyPerk(Resident resident, Rule rule) {
        if (rule.specialty() == null) {
            return null;
        }
        return switch (rule.specialty()) {
            case COPPER -> resident.hasPerk(Perks.NODE_SM_MASTER, Perks.METALLURGY)
                    ? null : "gui.bmfstown.resident.perk.msbname.1.0";
            case QUARTZ, PRISMARINE -> resident.hasPerk(Perks.NODE_SM_MASTER, Perks.CRYSTALLOGRAPHY)
                    ? null : "gui.bmfstown.resident.perk.msbname.1.1";
            case GLASS -> resident.hasPerk(Perks.NODE_SM_MASTER, Perks.SILICATE_TECHNOLOGY)
                    ? null : "gui.bmfstown.resident.perk.msbname.1.2";
            default -> null;
        };
    }

    @Nullable
    static Plan plan(ServerLevel level, Resident resident, Town town, BlockPos post) {
        boolean batch = resident.hasPerk(Perks.NODE_SM_ADEPT, Perks.BATCH_PROCESSING);
        boolean mix = resident.hasPerk(Perks.NODE_SM_ADEPT, Perks.HOMOGENIZATION);
        List<BlockPos> positions = loadedContainers(level, town).stream()
                .filter(pos -> !NavOps.blocked(resident, pos))
                .sorted(Comparator.comparingDouble((BlockPos pos) -> pos.distSqr(post))
                        .thenComparingLong(BlockPos::asLong)).toList();
        // Explicit player work takes precedence without changing salvage ordering when there is no sketch.
        Plan ordinaryCandidate = null;
        List<Source> leftovers = new ArrayList<>();
        BlockPos sample = null;
        int mixedSlots = 0;
        for (BlockPos pos : positions) {
            Container chest = JobKit.containerAt(level, pos);
            if (chest == null) {
                continue;
            }
            List<Pick> nearby = new ArrayList<>();
            for (int slot = 0; slot < chest.getContainerSize(); slot++) {
                ItemStack stack = chest.getItem(slot);
                if (com.bmf.bmfstown.sculpture.SculptureCraft.marked(stack)) {
                    ItemStack carved = com.bmf.bmfstown.sculpture.SculptureCraft.result(stack);
                    if (!carved.isEmpty()) return new Plan(List.of(new Pickup(pos, List.of(new Pick(slot,stack.copyWithCount(1))))),
                            List.of(new Round(carved.getItem(),1,1,carved)),null,null);
                    continue;
                }
                if (ordinaryCandidate != null) continue;
                if (sample == null && MasonMaterials.isNewSample(level, town, stack)) {
                    sample = pos;
                }
                Rule rule = MasonRecycling.ruleOf(stack);
                if (rule == null) {
                    continue;
                }
                if (stack.getCount() >= rule.batch() && MasonRecycling.canUse(level, resident, rule)) {
                    ordinaryCandidate = ordinary(chest, pos, rule, batch);
                    if (ordinaryCandidate != null) continue;
                }
                if (mix && rule.specialty() == null && leftovers.size() < MIXED_BOX_LIMIT
                        && mixedSlots < MIXED_SLOT_LIMIT) {
                    nearby.add(new Pick(slot, stack.copy()));
                    mixedSlots++;
                }
            }
            if (!nearby.isEmpty()) {
                leftovers.add(new Source(pos, nearby));
            }
        }
        if (ordinaryCandidate != null) return ordinaryCandidate;
        for (Source source : leftovers) {
            Plan local = mixed(List.of(source));
            if (local != null) {
                return local;
            }
        }
        if (leftovers.size() > 1) {
            Plan across = mixed(leftovers);
            if (across != null) {
                return across;
            }
        }
        return sample == null ? null : new Plan(List.of(new Pickup(sample, List.of())), List.of(), null, null);
    }

    @Nullable
    static Plan ordinary(Container chest, BlockPos pos, Rule rule, boolean batch) {
        int limit = rule.batch() * BATCH_MAX * (batch ? 2 : 1);
        List<Pick> stock = new ArrayList<>();
        int count = 0;
        for (int slot = 0; slot < chest.getContainerSize() && count < limit; slot++) {
            ItemStack stack = chest.getItem(slot);
            if (stack.is(rule.input()) && !com.bmf.bmfstown.sculpture.SculptureCraft.marked(stack)) {
                int take = Math.min(limit - count, stack.getCount());
                stock.add(new Pick(slot, stack.copyWithCount(take)));
                count += take;
            }
        }
        int batches = count / rule.batch();
        if (batches == 0) {
            return null;
        }
        List<Pick> picks = new ArrayList<>();
        int remaining = batches * rule.batch();
        for (Pick pick : stock) {
            int take = Math.min(remaining, pick.stack().getCount());
            if (take == 0) {
                break;
            }
            picks.add(new Pick(pick.slot(), pick.stack().copyWithCount(take)));
            remaining -= take;
        }
        List<Round> rounds = new ArrayList<>();
        for (int left = batches; left > 0; left -= BATCH_MAX) {
            int size = Math.min(left, BATCH_MAX);
            rounds.add(new Round(rule.output(), size * rule.amount(), size * rule.batch()));
        }
        return new Plan(List.of(new Pickup(pos, picks)), rounds, rule,
                rounds.size() > 1 ? Perks.BATCH_PROCESSING : null);
    }

    @Nullable
    private static Plan mixed(List<Source> sources) {
        for (SalvageRecipes.Line line : SalvageRecipes.Line.values()) {
            Map<Rule, Choice> choices = new LinkedHashMap<>();
            for (Source source : sources) {
                for (Pick pick : source.picks()) {
                    Rule rule = MasonRecycling.ruleOf(pick.stack());
                    if (rule == null || rule.output() != line.item()) {
                        continue;
                    }
                    Choice previous = choices.computeIfAbsent(rule, key -> new Choice(new ArrayList<>(), 0));
                    previous.parts().add(new Part(source.pos(), pick));
                    choices.put(rule, new Choice(previous.parts(), previous.size() + pick.stack().getCount()));
                }
            }
            if (choices.size() < 2) {
                continue;
            }
            Plan plan = solve(line, choices);
            if (plan != null) {
                return plan;
            }
        }
        return null;
    }

    @Nullable
    private static Plan solve(SalvageRecipes.Line line, Map<Rule, Choice> choices) {
        // 木材分母为 2、4、5、8，最小公倍数 40。石材及碎沙只需半份。
        int unit = line == SalvageRecipes.Line.WOOD ? 40 : 2;
        int max = BATCH_MAX * unit;
        Step[][] paths = new Step[3][max + 1];
        for (var entry : choices.entrySet()) {
            Rule rule = entry.getKey();
            int available = entry.getValue().size() % rule.batch();
            if (available == 0) {
                continue;
            }
            int perItem = unit * rule.amount() / rule.batch();
            for (int value = max; value >= 0; value--) {
                for (int kinds = 2; kinds >= 0; kinds--) {
                    Step previous = paths[kinds][value];
                    if (previous == null && (kinds != 0 || value != 0)) {
                        continue;
                    }
                    int nextKinds = Math.min(kinds + 1, 2);
                    for (int count = 1; count <= available && value + count * perItem <= max; count++) {
                        int total = value + count * perItem;
                        if (paths[nextKinds][total] == null) {
                            paths[nextKinds][total] = new Step(previous, rule, count);
                        }
                    }
                }
            }
        }
        for (int value = unit; value <= max; value += unit) {
            if (paths[2][value] != null) {
                return assembleMixed(line.item(), value / unit, choices, paths[2][value]);
            }
        }
        return null;
    }

    private static Plan assembleMixed(Item output, int count, Map<Rule, Choice> choices, Step result) {
        Map<BlockPos, List<Pick>> boxes = new LinkedHashMap<>();
        int consumed = 0;
        for (Step step = result; step != null; step = step.previous()) {
            int left = step.count();
            for (Part part : choices.get(step.rule()).parts()) {
                int take = Math.min(left, part.pick().stack().getCount());
                if (take == 0) {
                    break;
                }
                boxes.computeIfAbsent(part.pos(), key -> new ArrayList<>())
                        .add(new Pick(part.pick().slot(), part.pick().stack().copyWithCount(take)));
                consumed += take;
                left -= take;
            }
        }
        List<Pickup> pickups = boxes.entrySet().stream()
                .map(e -> new Pickup(e.getKey(), e.getValue())).toList();
        return new Plan(pickups, List.of(new Round(output, count, consumed)), null, Perks.HOMOGENIZATION);
    }

    private MasonSalvagePlanner() {}
}
