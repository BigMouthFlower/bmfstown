package com.bmf.bmfstown.sculpture;

import com.bmf.bmfstown.BmfTown;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.SoundType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.*;

public final class SculptureBlocks {
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(BmfTown.MOD_ID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(BmfTown.MOD_ID);
    private static final DeferredRegister<BlockEntityType<?>> TYPES = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE,BmfTown.MOD_ID);
    public static final DeferredBlock<SculptureBlock> BLOCK = BLOCKS.registerBlock("stone_sculpture", SculptureBlock::new,
        BlockBehaviour.Properties.of().strength(1.5f).sound(SoundType.STONE).noOcclusion().pushReaction(net.minecraft.world.level.material.PushReaction.BLOCK));
    public static final DeferredBlock<SculpturePart> PART = BLOCKS.registerBlock("sculpture_part", SculpturePart::new,
        BlockBehaviour.Properties.of().strength(1.5f).sound(SoundType.STONE).noOcclusion().noLootTable().pushReaction(net.minecraft.world.level.material.PushReaction.BLOCK));
    public static final DeferredItem<BlockItem> ITEM = ITEMS.registerSimpleBlockItem(BLOCK, new Item.Properties().stacksTo(1));
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<SculptureBlockEntity>> TYPE = TYPES.register("stone_sculpture",
        () -> BlockEntityType.Builder.of(SculptureBlockEntity::new,BLOCK.get()).build(null));
    public static void register(IEventBus bus) {BLOCKS.register(bus); ITEMS.register(bus); TYPES.register(bus);}
    private SculptureBlocks() {}
}
