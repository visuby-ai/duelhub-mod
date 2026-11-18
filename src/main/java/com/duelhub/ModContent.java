package com.duelhub;

import com.duelhub.block.DuelTableBlock;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.function.Supplier;

/** Blocks, items and the creative tab. */
public final class ModContent {
    private ModContent() {}

    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(DuelHub.MODID);
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(DuelHub.MODID);
    public static final DeferredRegister<CreativeModeTab> TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, DuelHub.MODID);

    public static final DeferredBlock<Block> DUEL_TABLE = BLOCKS.register("duel_table",
            () -> new DuelTableBlock(BlockBehaviour.Properties.of().strength(2.0f).sound(SoundType.WOOD).noOcclusion()));
    public static final DeferredItem<BlockItem> DUEL_TABLE_ITEM = ITEMS.registerSimpleBlockItem("duel_table", DUEL_TABLE);

    public static final Supplier<CreativeModeTab> TAB = TABS.register("main", () -> CreativeModeTab.builder()
            .title(Component.translatable("itemGroup.duelhub"))
            .icon(() -> new ItemStack(DUEL_TABLE_ITEM.get()))
            .displayItems((params, out) -> out.accept(DUEL_TABLE_ITEM.get()))
            .build());

    static void register(IEventBus bus) {
        BLOCKS.register(bus);
        ITEMS.register(bus);
        TABS.register(bus);
    }
}
