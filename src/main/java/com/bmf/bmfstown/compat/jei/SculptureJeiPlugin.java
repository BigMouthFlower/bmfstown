package com.bmf.bmfstown.compat.jei;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.sculpture.SculptureCraft;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.helpers.IGuiHelper;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.registration.IRecipeCatalystRegistration;
import mezz.jei.api.registration.IRecipeCategoryRegistration;
import mezz.jei.api.registration.IRecipeRegistration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.fml.ModList;
import org.apache.maven.artifact.versioning.DefaultArtifactVersion;

import java.util.ArrayList;
import java.util.List;
import mezz.jei.api.registration.IAdvancedRegistration;

/** JEI discovers this class; no common or server code references the optional API. */
@JeiPlugin
public final class SculptureJeiPlugin implements IModPlugin {
    public record Example(List<ItemStack> sketches, List<ItemStack> statues) {}
    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("bmfstown", "mason_carving");
    private static final String MIN_VERSION = "19.21.1.304";
    private static final String MAX_VERSION = "19.76.1.484";
    private static final class Types {
        private static final RecipeType<Example> CARVING = new RecipeType<>(ID, Example.class);
    }

    private final boolean compatible = ModList.get().getModContainerById("jei").map(jei -> {
        var version = jei.getModInfo().getVersion();
        return version.compareTo(new DefaultArtifactVersion(MIN_VERSION)) >= 0
            && version.compareTo(new DefaultArtifactVersion(MAX_VERSION)) <= 0;
    }).orElse(false);

    private SmithJeiCatalog smith() {
        return StateHolder.SERVICES;
    }
    // Keep optimizer and language-server linkage out of discovery when the optional API is unsupported.
    private static final class StateHolder {
        private static final SmithJeiCatalog SERVICES = new SmithJeiCatalog();
    }
    @Override public ResourceLocation getPluginUid() { return ID; }

    @Override public void registerCategories(IRecipeCategoryRegistration reg) {
        if (compatible) {
            var gui = reg.getJeiHelpers().getGuiHelper();
            reg.addRecipeCategories(new Carving(gui), new SmithJeiCategory(gui));
        } else {
            BmfTown.LOGGER.info("BMF profession pages are disabled outside the supported range {}–{}.", MIN_VERSION, MAX_VERSION);
        }
    }

    @Override public void registerRecipeCatalysts(IRecipeCatalystRegistration reg) {
        if (!compatible) return;
        reg.addRecipeCatalysts(Types.CARVING, Items.STONECUTTER);
        reg.addRecipeCatalysts(SmithJeiCategory.TYPE, Items.ANVIL, Items.BLAST_FURNACE, Items.SMITHING_TABLE, Items.CAULDRON);
    }

    @Override public void registerAdvanced(IAdvancedRegistration reg) {
        if (compatible) reg.addRecipeManagerPlugin(smith());
    }

    @Override public void registerRecipes(IRecipeRegistration reg) {
        if (!compatible) return;
        var examples = new ArrayList<Example>();
        for (Item item : BuiltInRegistries.ITEM) {
            if (!(item instanceof BlockItem)) continue;
            ItemStack material = new ItemStack(item);
            if (!SculptureCraft.supports(material)) continue;
            var sketches = new ArrayList<ItemStack>();
            var statues = new ArrayList<ItemStack>();
            for (String id : List.of("bmfstown:resident", "minecraft:cow", "minecraft:sheep", "minecraft:pig", "minecraft:chicken")) {
                var blank = SculptureCraft.example(material, id);
                var result = SculptureCraft.result(blank);
                if (!result.isEmpty()) { sketches.add(blank); statues.add(result); }
            }
            if (!sketches.isEmpty()) examples.add(new Example(List.copyOf(sketches), List.copyOf(statues)));
        }
        reg.addRecipes(Types.CARVING, examples);
        smith().load();
    }

    private static final class Carving implements IRecipeCategory<Example> {
        private final IDrawable icon;
        private final IDrawable arrow;
        Carving(IGuiHelper gui) {
            icon = gui.createDrawableItemLike(Items.STONECUTTER);
            arrow = gui.getRecipeArrow();
        }
        @Override public IDrawable getIcon() { return icon; }
        @Override public RecipeType<Example> getRecipeType() { return Types.CARVING; }
        @Override public Component getTitle() { return Component.translatable("jei.bmfstown.sculpture.title"); }
        @Override public int getWidth() { return 148; }
        @Override public int getHeight() { return 88; }

        @Override public void setRecipe(IRecipeLayoutBuilder layout, Example row, IFocusGroup focus) {
            var input = layout.addInputSlot(40, 2).setStandardSlotBackground().addItemStacks(row.sketches());
            var result = layout.addOutputSlot(91, 2).setOutputSlotBackground().addItemStacks(row.statues());
            layout.createFocusLink(input, result);
        }

        // The category draw hook is shared by older and newer NeoForge JEI 19 releases.
        @Override public void draw(Example row, IRecipeSlotsView slots, GuiGraphics gfx, double mouseX, double mouseY) {
            arrow.draw(gfx, 61, 3);
            label(gfx, "sketch", 26);
            label(gfx, "workshop", 49);
            label(gfx, "perk", 73);
        }

        private void label(GuiGraphics gfx, String key, int y) {
            var font = Minecraft.getInstance().font;
            for (var line : font.split(Component.translatable("jei.bmfstown.sculpture." + key), getWidth() - 4)) {
                if (y + font.lineHeight > getHeight()) break;
                gfx.drawString(font, line, 2, y, 0xff373737, false);
                y += font.lineHeight;
            }
        }
    }
}
