package com.bmf.bmfstown.compat.jei;

import com.bmf.bmfstown.smith.SmithGear;
import com.bmf.bmfstown.smithing.SmithOrders;
import mezz.jei.api.recipe.*;
import mezz.jei.api.recipe.advanced.IRecipeManagerPlugin;
import mezz.jei.api.recipe.category.IRecipeCategory;
import net.minecraft.client.Minecraft;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.*;

import java.util.*;

/** Read-only examples. Commissioning and inventory mutation stay server-side. */
final class SmithJeiCatalog implements IRecipeManagerPlugin {
    record Variant(ItemStack host, ItemStack cost, ItemStack product, ItemStack returned) {}
    record Row(String action, List<Variant> variants) {}
    private List<Row> rows = List.of();
    private record Entry(String action, Variant variant) {}
    private final Map<Item,List<Entry>> inputs = new IdentityHashMap<>(), outputs = new IdentityHashMap<>();
    private static void index(Map<Item,List<Entry>> map,Entry e,ItemStack first,ItemStack second){
        map.computeIfAbsent(first.getItem(), ignored->new ArrayList<>()).add(e);
        if(!second.isEmpty()&&!second.is(first.getItem())) map.computeIfAbsent(second.getItem(), ignored->new ArrayList<>()).add(e);
    }


    void load() {
        rows=List.of(); inputs.clear(); outputs.clear();
        var level = Minecraft.getInstance().level;
        if (level == null) { rows = List.of(); return; }
        var registry = level.registryAccess();
        var items = BuiltInRegistries.ITEM.stream().map(Item::getDefaultInstance).filter(s -> !s.isEmpty()).toList();
        var hosts = items.stream().filter(ItemStack::isDamageableItem).toList();
        var repairMats = new IdentityHashMap<Item,List<ItemStack>>();
        var result = new ArrayList<Row>();
        for (String op : SmithOrders.ACTIONS) {
            var examples = new ArrayList<Variant>();
            for (var raw : hosts) {
                var input = raw.copyWithCount(1);
                var cost = ItemStack.EMPTY;
                var returned = ItemStack.EMPTY;
                if (op.equals("repair") || op.equals("repair_wing")) {
                    var work = input;
                    if (op.equals("repair_wing")) {
                        work = new ItemStack(Items.ELYTRA);
                        work.setDamageValue(Math.max(1,work.getMaxDamage()/3));
                        if (!SmithGear.install(input,"wing",work,registry)) continue;
                    } else work.setDamageValue(Math.max(1,work.getMaxDamage()/3));
                    var target = work;
                    var mats = repairMats.computeIfAbsent(work.getItem(), k -> items.stream().filter(m -> SmithOrders.repairMat(target,m)).toList());
                    var done = input.copy();
                    if (op.equals("repair")) done.setDamageValue(0);
                    else {
                        var wing = SmithGear.part(done,"wing",registry);
                        wing.setDamageValue(0); SmithGear.updateWing(done,wing,registry);
                    }
                    for (var m : mats) examples.add(new Variant(input,m.copyWithCount(SmithOrders.repairCost(work,null)),done,returned));
                    continue;
                }
                ItemStack done;
                if (op.equals("rename")) {
                    done = input.copy(); done.set(DataComponents.CUSTOM_NAME,Component.translatable("jei.bmfstown.smith.sample_name"));
                } else if (op.startsWith("remove_")) {
                    String part = op.substring(7);
                    if (!SmithGear.install(input,part,SmithGear.material(input,part),registry)) continue;
                    done = input.copy(); returned = SmithGear.detach(done,part,registry);
                } else {
                    done = input.copy();
                    cost = SmithGear.material(input,op);
                    if (!SmithGear.install(done,op,cost,registry)) continue;
                }
                examples.add(new Variant(input,cost,done,returned));
            }
            if (!examples.isEmpty()) result.add(new Row(op,List.copyOf(examples)));
        }
        rows = List.copyOf(result);
        for(var row:rows) for(var v:row.variants()){
            var e=new Entry(row.action(),v);
            index(inputs,e,v.host(),v.cost());
            index(outputs,e,v.product(),v.returned());
        }
    }

    /** Match only this mod's recipe lookup; do not override subtypes for vanilla or third-party equipment. */
    private static boolean matches(ItemStack focus, ItemStack example, boolean output, String action) {
        if (example.isEmpty() || !focus.is(example.getItem())) return false;
        // A bare item from the ingredient panel means "all variants of this item".
        boolean modified = SmithGear.PARTS.stream().anyMatch(p -> SmithGear.has(focus,p))
                || SmithGear.has(focus,"temper") || SmithGear.has(focus,"quench");
        if (!modified) return true;
        if (action.equals("repair_wing") && SmithGear.has(focus,"wing") && SmithGear.has(example,"wing")) return true;
        if (!output && (action.equals("repair") || action.equals("rename"))) return true;
        if (action.startsWith("remove_") && !output) return SmithGear.has(focus,action.substring(7));
        if (output && !action.startsWith("remove_") && (SmithGear.PARTS.contains(action) || action.equals("temper") || action.equals("quench")))
            return SmithGear.has(focus,action) && SmithGear.has(example,action);
        if (!output && SmithGear.supports(focus,action)) return true;
        return ItemStack.isSameItemSameComponents(focus,example);
    }
    private <V> List<Row> focused(IFocus<V> f) {
        var stack = f.getTypedValue().getItemStack().orElse(ItemStack.EMPTY);
        if (stack.isEmpty()) return List.of();
        if (f.getRole() != RecipeIngredientRole.OUTPUT && f.getRole() != RecipeIngredientRole.INPUT) return List.of();
        boolean output=f.getRole()==RecipeIngredientRole.OUTPUT;
        var candidates=(output?outputs:inputs).get(stack.getItem());
        if(candidates==null)return List.of();
        var byOp=new LinkedHashMap<String,List<Variant>>();
        for(var e:candidates){
            var v=e.variant();
            boolean keep=output ? matches(stack,v.product,true,e.action()) || (!v.returned.isEmpty() && stack.is(v.returned.getItem()))
                    : matches(stack,v.host,false,e.action()) || (!v.cost.isEmpty() && stack.is(v.cost.getItem()));
            if(keep)byOp.computeIfAbsent(e.action(),ignored->new ArrayList<>()).add(v);
        }
        return byOp.entrySet().stream().map(e->new Row(e.getKey(),List.copyOf(e.getValue()))).toList();
    }
    @Override public <V> List<RecipeType<?>> getRecipeTypes(IFocus<V> f) {
        return focused(f).isEmpty()?List.of():List.of(SmithJeiCategory.TYPE);
    }
    @Override public <T,V> List<T> getRecipes(IRecipeCategory<T> category,IFocus<V> f) {
        return category.getRecipeType().equals(SmithJeiCategory.TYPE)
                ? focused(f).stream().<T>map(category.getRecipeType().getRecipeClass()::cast).toList() : List.of();
    }
    @Override public <T> List<T> getRecipes(IRecipeCategory<T> category) {
        return category.getRecipeType().equals(SmithJeiCategory.TYPE)
                ? rows.stream().<T>map(category.getRecipeType().getRecipeClass()::cast).toList() : List.of();
    }
}