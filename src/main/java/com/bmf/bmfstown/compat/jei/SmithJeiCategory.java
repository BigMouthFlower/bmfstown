package com.bmf.bmfstown.compat.jei;

import com.bmf.bmfstown.entity.SmithWork;
import mezz.jei.api.gui.builder.*;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.helpers.IGuiHelper;
import mezz.jei.api.recipe.*;
import mezz.jei.api.recipe.category.IRecipeCategory;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.*;

import java.util.*;

final class SmithJeiCategory implements IRecipeCategory<SmithJeiCatalog.Row> {
    static final RecipeType<SmithJeiCatalog.Row> TYPE = new RecipeType<>(
            ResourceLocation.fromNamespaceAndPath("bmfstown","smith_commission"), SmithJeiCatalog.Row.class);
    private final IDrawable icon, arrow;
    SmithJeiCategory(IGuiHelper gui) { icon=gui.createDrawableItemLike(Items.ANVIL); arrow=gui.getRecipeArrow(); }
    @Override public IDrawable getIcon(){return icon;}
    @Override public RecipeType<SmithJeiCatalog.Row> getRecipeType(){return TYPE;}
    @Override public Component getTitle(){return Component.translatable("gui.bmfstown.smith_order.title");}
    @Override public int getWidth(){return 166;}
    @Override public int getHeight(){return 132;}

    @Override public void setRecipe(IRecipeLayoutBuilder layout,SmithJeiCatalog.Row row,IFocusGroup focus){
        var variants=row.variants();
        var linked=new ArrayList<IIngredientAcceptor<?>>();
        linked.add(layout.addInputSlot(13,15).setStandardSlotBackground().addItemStacks(variants.stream().map(SmithJeiCatalog.Variant::host).toList()));
        if (!variants.getFirst().cost().isEmpty())
            linked.add(layout.addInputSlot(43,15).setStandardSlotBackground().addItemStacks(variants.stream().map(SmithJeiCatalog.Variant::cost).toList()));
        linked.add(layout.addOutputSlot(100,15).setOutputSlotBackground().addItemStacks(variants.stream().map(SmithJeiCatalog.Variant::product).toList()));
        if (!variants.getFirst().returned().isEmpty())
            linked.add(layout.addOutputSlot(133,15).setStandardSlotBackground().addItemStacks(variants.stream().map(SmithJeiCatalog.Variant::returned).toList()));
        layout.createFocusLink(linked.toArray(IIngredientAcceptor<?>[]::new));
    }
    private static Component txt(String k,Object... args){return Component.translatable("jei.bmfstown.smith."+k,args);}
    private static Component station(SmithWork.Station s) {
        return switch(s){
            case ANVIL -> Items.ANVIL.getDescription();
            case FURNACE -> Items.BLAST_FURNACE.getDescription();
            case TABLE -> Items.SMITHING_TABLE.getDescription();
            case COOL -> Component.translatable("gui.bmfstown.smith_order.station.cool");
            case CAULDRON -> Component.translatable("block.minecraft.water_cauldron");
        };
    }
    private static int drawText(GuiGraphics g,Component text,int y,int color) {
        var font=Minecraft.getInstance().font;
        for(var line: font.split(text,162)){g.drawString(font,line,2,y,color,false); y+=font.lineHeight+1;}
        return y;
    }
    @Override public void draw(SmithJeiCatalog.Row row,IRecipeSlotsView slots,GuiGraphics g,double mx,double my){
        String action=row.action();var op=SmithWork.op(action);var req=SmithWork.requirement(op);
        var font=Minecraft.getInstance().font;
        g.drawString(font,Component.translatable("gui.bmfstown.smith_order.op."+action),2,0,0xff493522,false);
        arrow.draw(g,70,15);
        if (!row.variants().getFirst().cost().isEmpty()) g.drawString(font,"+",33,19,0xff3a3835,false);
        if (!row.variants().getFirst().returned().isEmpty()) g.drawString(font,"+",121,19,0xff3a3835,false);
        int y=drawText(g,txt("time", SmithWork.baseSeconds(op), req==null ? txt("base") : Component.translatable(req.translation())),40,0xff342d25);
        MutableComponent stations=Component.empty(); boolean first=true;
        for(var step:SmithWork.steps(op)){if(!first)stations.append(" → ");stations.append(station(step));first=false;}
        y=drawText(g,stations,y+1,0xff56432c);
        String desc=action.startsWith("remove_") ? (row.variants().getFirst().returned().isEmpty()?"discard":"return") : action;
        drawText(g,txt("effect."+desc),y+2,0xff323232);
        drawText(g,txt("details"),getHeight()-10,0xff5f503f);
    }
    @Override public void getTooltip(mezz.jei.api.gui.builder.ITooltipBuilder tip,SmithJeiCatalog.Row row,IRecipeSlotsView slots,double x,double y){
        if(y>=getHeight()-14) tip.addAll(List.of(txt("timing1"),txt("timing2"),txt("timing3")));
    }
}
