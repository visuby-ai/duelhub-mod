package com.duelhub.block;

import com.duelhub.ModContent;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** On the table's first block only: lets the client draw the live duel over the whole table. Keeps no data. */
public class DuelTableBlockEntity extends BlockEntity {
    public DuelTableBlockEntity(BlockPos pos, BlockState state) { super(ModContent.DUEL_TABLE_BE.get(), pos, state); }
}
