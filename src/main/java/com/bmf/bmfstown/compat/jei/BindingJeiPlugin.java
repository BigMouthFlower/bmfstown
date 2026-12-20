package com.bmf.bmfstown.compat.jei;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.ModDataComponents;
import com.bmf.bmfstown.ModItems;
import com.bmf.bmfstown.book.BookBinding;
import com.bmf.bmfstown.book.BookContent;
import com.bmf.bmfstown.book.BookDraft;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.gui.builder.IIngredientAcceptor;
import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.builder.ITooltipBuilder;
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
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.fml.ModList;
import org.apache.maven.artifact.versioning.DefaultArtifactVersion;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Display-only JEI examples for scholar book binding. No recipe transfer handler
 * or server code is registered here; the actual book changes stay in BindingOrders.
 */
@JeiPlugin
public final class BindingJeiPlugin implements IModPlugin {
    public record Variant(ItemStack book, ItemStack material, ItemStack result, ItemStack returned) {}
    public record Row(String action, List<Variant> variants) {
        boolean hasMaterial() {
            return !variants.isEmpty() && !variants.getFirst().material().isEmpty();
        }
        boolean hasReturned() {
            return !variants.isEmpty() && !variants.getFirst().returned().isEmpty();
        }
    }

    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("bmfstown", "book_binding");
    private static final String MIN_VERSION = "19.21.1.304";
    private static final String MAX_VERSION = "19.76.1.484";
    private static final class Types {
        private static final RecipeType<Row> BINDING = new RecipeType<>(ID, Row.class);
    }

    private final boolean compatible = ModList.get().getModContainerById("jei").map(jei -> {
        var version = jei.getModInfo().getVersion();
        return version.compareTo(new DefaultArtifactVersion(MIN_VERSION)) >= 0
            && version.compareTo(new DefaultArtifactVersion(MAX_VERSION)) <= 0;
    }).orElse(false);

    @Override public ResourceLocation getPluginUid() { return ID; }

    @Override public void registerCategories(IRecipeCategoryRegistration reg) {
        if (compatible) {
            reg.addRecipeCategories(new BindingCategory(reg.getJeiHelpers().getGuiHelper()));
        } else {
            BmfTown.LOGGER.info("BMF scholar binding page is disabled outside the supported range {}–{}.", MIN_VERSION, MAX_VERSION);
        }
    }

    @Override public void registerRecipeCatalysts(IRecipeCatalystRegistration reg) {
        if (compatible) reg.addRecipeCatalysts(Types.BINDING, Items.LECTERN);
    }

    @Override public void registerRecipes(IRecipeRegistration reg) {
        if (compatible) reg.addRecipes(Types.BINDING, rows());
    }

    private static List<Row> rows() {
        // One concrete finished book per theme; BookContent keeps each copy a real finished book.
        var samples = List.of(
                new BookDraft.Idle(147L),
                new BookDraft.Unlock("unlock.alchemy.haste"),
                new BookDraft.Perk("warrior_missile_guard", "warrior", 0, 30),
                new BookDraft.Unlock("horror_glow_lichen#1"));
        var inlays = new ArrayList<BookBinding.Inlay>();
        for (var inlay : BookBinding.Inlay.values()) {
            if (inlay != BookBinding.Inlay.NONE) inlays.add(inlay);
        }

        var apply = new ArrayList<Variant>();
        var remove = new ArrayList<Variant>();
        var removeTrial = new ArrayList<Variant>();
        var replace = new ArrayList<Variant>();
        var replaceTrial = new ArrayList<Variant>();
        for (var draft : samples) {
            for (var inlay : inlays) {
                var plain = finished(draft);
                var decorated = plain.copy();
                var applyRefund = BookBinding.applyPaid(decorated, inlay);
                apply.add(new Variant(plain, material(inlay), decorated, applyRefund));

                var paid = paidBook(draft, inlay);
                var removed = paid.copy();
                var refund = BookBinding.applyPaid(removed, BookBinding.Inlay.NONE);
                remove.add(new Variant(paid, ItemStack.EMPTY, removed, refund));

                var trial = trialBook(draft, inlay);
                var trialRemoved = trial.copy();
                var trialRefund = BookBinding.applyPaid(trialRemoved, BookBinding.Inlay.NONE);
                removeTrial.add(new Variant(trial, ItemStack.EMPTY, trialRemoved, trialRefund));

                for (var replacement : inlays) {
                    if (replacement == inlay) continue;

                    var oldPaid = paid.copy();
                    var changed = oldPaid.copy();
                    var oldRefund = BookBinding.applyPaid(changed, replacement);
                    replace.add(new Variant(oldPaid, material(replacement), changed, oldRefund));

                    var oldTrial = trial.copy();
                    var trialChanged = oldTrial.copy();
                    var trialOldRefund = BookBinding.applyPaid(trialChanged, replacement);
                    replaceTrial.add(new Variant(oldTrial, material(replacement), trialChanged, trialOldRefund));
                }
            }
        }
        return List.of(
                new Row("apply", List.copyOf(apply)),
                new Row("remove", List.copyOf(remove)),
                new Row("remove_trial", List.copyOf(removeTrial)),
                new Row("replace", List.copyOf(replace)),
                new Row("replace_trial", List.copyOf(replaceTrial)));
    }

    private static ItemStack finished(BookDraft draft) {
        ItemStack book = new ItemStack(ModItems.FINISHED_BOOK.get());
        book.set(ModDataComponents.BOOK_CONTENT.get(),
                BookContent.startWriting(new UUID(0L, 0L), "Scholar", draft, 1L).withProgressAdded(1L));
        return book;
    }

    private static ItemStack paidBook(BookDraft draft, BookBinding.Inlay inlay) {
        var stack = finished(draft);
        BookBinding.applyPaid(stack, inlay);
        return stack;
    }

    /** Older trial ornaments had the inlay key but never the paid marker. */
    private static ItemStack trialBook(BookDraft draft, BookBinding.Inlay inlay) {
        var stack = finished(draft);
        BookBinding.set(stack, inlay);
        return stack;
    }

    private static ItemStack material(BookBinding.Inlay inlay) {
        return new ItemStack(BookBinding.material(inlay), 1);
    }

    private static final class BindingCategory implements IRecipeCategory<Row> {
        private final IDrawable icon;
        private final IDrawable arrow;

        BindingCategory(IGuiHelper gui) {
            icon = gui.createDrawableItemLike(Items.LECTERN);
            arrow = gui.getRecipeArrow();
        }

        @Override public IDrawable getIcon() { return icon; }
        @Override public RecipeType<Row> getRecipeType() { return Types.BINDING; }
        @Override public Component getTitle() { return Component.translatable("jei.bmfstown.binding.title"); }
        @Override public int getWidth() { return 166; }
        @Override public int getHeight() { return 150; }

        @Override public void setRecipe(IRecipeLayoutBuilder layout, Row row, IFocusGroup focus) {
            var books = new ArrayList<ItemStack>();
            var materials = new ArrayList<ItemStack>();
            var results = new ArrayList<ItemStack>();
            var returns = new ArrayList<ItemStack>();
            for (var variant : row.variants()) {
                books.add(variant.book());
                if (row.hasMaterial()) materials.add(variant.material());
                results.add(variant.result());
                if (row.hasReturned()) returns.add(variant.returned());
            }
            var linked = new ArrayList<IIngredientAcceptor<?>>();
            linked.add(layout.addInputSlot(13, 15).setStandardSlotBackground().addItemStacks(books));
            if (row.hasMaterial())
                linked.add(layout.addInputSlot(43, 15).setStandardSlotBackground().addItemStacks(materials));
            linked.add(layout.addOutputSlot(100, 15).setOutputSlotBackground().addItemStacks(results));
            if (row.hasReturned())
                linked.add(layout.addOutputSlot(133, 15).setStandardSlotBackground().addItemStacks(returns));
            layout.createFocusLink(linked.toArray(IIngredientAcceptor<?>[]::new));
        }

        @Override public void draw(Row row, IRecipeSlotsView slots, GuiGraphics gfx, double mouseX, double mouseY) {
            var font = Minecraft.getInstance().font;
            gfx.drawString(font, Component.translatable("jei.bmfstown.binding.action." + row.action()),
                    2, 0, 0xff493522, false);
            arrow.draw(gfx, 70, 15);
            if (row.hasMaterial()) gfx.drawString(font, "+", 33, 19, 0xff3a3835, false);
            if (row.hasReturned()) gfx.drawString(font, "+", 121, 19, 0xff3a3835, false);

            int y = 40;
            y = text(gfx, Component.translatable("jei.bmfstown.binding.effect." + row.action()),
                    y, 0xff342d25, 102);
            y = text(gfx, entry(), y + 2, 0xff56432c, 127);
            text(gfx, Component.translatable("jei.bmfstown.binding.perk"), y + 2, 0xff323232, 139);
            gfx.drawString(font, Component.translatable("jei.bmfstown.binding.details"),
                    2, getHeight() - 10, 0xff5f503f, false);
        }

        private static Component entry() {
            return Component.translatable("jei.bmfstown.binding.entry.lectern")
                    .append(Component.literal(" · "))
                    .append(Component.translatable("jei.bmfstown.binding.entry.personal"))
                    .append(Component.literal(" · "))
                    .append(Component.translatable("jei.bmfstown.binding.entry.plan"));
        }

        private static int text(GuiGraphics gfx, Component text, int y, int color, int bottom) {
            var font = Minecraft.getInstance().font;
            for (var line : font.split(text, 162)) {
                if (y + font.lineHeight > bottom) break;
                gfx.drawString(font, line, 2, y, color, false);
                y += font.lineHeight + 1;
            }
            return y;
        }

        @Override public void getTooltip(ITooltipBuilder tip, Row row, IRecipeSlotsView slots, double mouseX, double mouseY) {
            if (mouseY >= getHeight() - 14) {
                tip.addAll(List.of(
                        Component.translatable("jei.bmfstown.binding.detail1"),
                        Component.translatable("jei.bmfstown.binding.detail2"),
                        Component.translatable("jei.bmfstown.binding.detail3")));
            }
        }
    }
}
