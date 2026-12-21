package com.bmf.bmfstown.sculpture;

import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** Immutable carving subject, independent of whether its model is still in this world. */
public final class SculptureBlockEntity extends BlockEntity {
    private CompoundTag motif = new CompoundTag();
    public SculptureBlockEntity(BlockPos pos, BlockState state) {super(SculptureBlocks.TYPE.get(),pos,state);}
    public String subject(){return motif.getString("Subject");}
    public String skin(){return motif.getString("Skin");}
    public String gear(String slot){return motif.getCompound("CarvedGear").getString(slot);}
    public boolean leftHanded(){return motif.getBoolean("LeftHanded");}
    public boolean relief(){return !motif.contains("Relief") || motif.getBoolean("Relief");}
    public BlockState material(){
        var id=ResourceLocation.tryParse(motif.getString("Material"));
        return (id==null ? Blocks.STONE : BuiltInRegistries.BLOCK.getOptional(id).orElse(Blocks.STONE)).defaultBlockState();
    }
    public CompoundTag motif(){return motif.copy();}
    /** Detached, non-ticking view used by the item renderer, never registered with any level. */
    public static SculptureBlockEntity displayPreview(net.minecraft.world.item.ItemStack stack){
        var t=SculptureCraft.motif(stack,"Sculpture");
        var state=SculptureBlocks.BLOCK.get().defaultBlockState()
            .setValue(SculptureForm.FORM,SculptureForm.of(t.getString("Subject")))
            .setValue(net.minecraft.world.level.block.HorizontalDirectionalBlock.FACING,net.minecraft.core.Direction.SOUTH);
        var view=new SculptureBlockEntity(BlockPos.ZERO,state);view.motif=t;return view;
    }
    void setMotif(CompoundTag t){motif=t.copy();setChanged();if(level!=null)level.sendBlockUpdated(worldPosition,getBlockState(),getBlockState(),3);}
    void toggle(){var t=motif();t.putBoolean("Relief",!relief());setMotif(t);}
    @Override protected void loadAdditional(CompoundTag t, HolderLookup.Provider r){super.loadAdditional(t,r);motif=new CompoundTag();
        for (var k : new String[]{"Subject","Material","Skin","Name"}) if (t.contains(k, net.minecraft.nbt.Tag.TAG_STRING)) motif.putString(k, t.getString(k));if(t.contains("CarvedGear",net.minecraft.nbt.Tag.TAG_COMPOUND))motif.put("CarvedGear",t.getCompound("CarvedGear").copy());if(t.getBoolean("LeftHanded"))motif.putBoolean("LeftHanded",true);if(t.hasUUID("Author"))motif.putUUID("Author",t.getUUID("Author"));if(t.contains("Relief"))motif.putBoolean("Relief",t.getBoolean("Relief"));}
    @Override protected void saveAdditional(CompoundTag t,HolderLookup.Provider r){super.saveAdditional(t,r);t.merge(motif);}
    @Override public CompoundTag getUpdateTag(HolderLookup.Provider r){return saveWithoutMetadata(r);}
    @Override public ClientboundBlockEntityDataPacket getUpdatePacket(){return ClientboundBlockEntityDataPacket.create(this);}
}
