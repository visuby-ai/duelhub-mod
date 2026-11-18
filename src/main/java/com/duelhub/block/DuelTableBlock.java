package com.duelhub.block;

import com.duelhub.server.ServerDuels;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * A 3×2 duel table: placing it fills six blocks (breaking one breaks all). Right-click it to sit down and
 * create a room or join the one waiting there; the duel is then played on the table, and everyone around sees it.
 */
public class DuelTableBlock extends HorizontalDirectionalBlock implements EntityBlock {
    public static final IntegerProperty PX = IntegerProperty.create("px", 0, 2);
    public static final IntegerProperty PZ = IntegerProperty.create("pz", 0, 1);
    private static final VoxelShape SHAPE = Block.box(0, 0, 0, 16, 13, 16);
    public static final com.mojang.serialization.MapCodec<DuelTableBlock> CODEC = simpleCodec(DuelTableBlock::new);

    public DuelTableBlock(Properties props) {
        super(props);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH).setValue(PX, 1).setValue(PZ, 0));
    }

    @Override protected com.mojang.serialization.MapCodec<? extends HorizontalDirectionalBlock> codec() { return CODEC; }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> b) { b.add(FACING, PX, PZ); }
    @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) { return SHAPE; }

    public static BlockPos master(BlockPos pos, BlockState s) {
        Direction f = s.getValue(FACING);
        return pos.relative(f.getClockWise(), -s.getValue(PX)).relative(f, -s.getValue(PZ));
    }
    public static boolean isMaster(BlockState s) { return s.getValue(PX) == 0 && s.getValue(PZ) == 0; }

    /** The clicked spot becomes the middle of the near long edge; all six blocks must be free. */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        Direction f = ctx.getHorizontalDirection();
        BlockPos master = ctx.getClickedPos().relative(f.getClockWise(), -1);
        TableLayout t = new TableLayout(master, f);
        for (int x = 0; x < 3; x++) for (int z = 0; z < 2; z++) {
            BlockPos p = t.part(x, z);
            if (!ctx.getLevel().getBlockState(p).canBeReplaced(ctx) || !ctx.getLevel().getWorldBorder().isWithinBounds(p) || p.getY() >= ctx.getLevel().getMaxBuildHeight()) return null;
        }
        return defaultBlockState().setValue(FACING, f).setValue(PX, 1).setValue(PZ, 0);
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
        if (level.isClientSide) return;
        TableLayout t = new TableLayout(master(pos, state), state.getValue(FACING));
        for (int x = 0; x < 3; x++) for (int z = 0; z < 2; z++) {
            BlockPos p = t.part(x, z);
            if (!p.equals(pos)) level.setBlock(p, state.setValue(PX, x).setValue(PZ, z), 3);
        }
    }

    /** Breaking any part removes the whole table (one item drops, from the broken part). */
    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide) {
            TableLayout t = new TableLayout(master(pos, state), state.getValue(FACING));
            for (int x = 0; x < 3; x++) for (int z = 0; z < 2; z++) {
                BlockPos p = t.part(x, z);
                if (!p.equals(pos) && level.getBlockState(p).is(this)) level.setBlock(p, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 35);
            }
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean moved) {
        if (!level.isClientSide && !newState.is(this) && isMaster(state)) ServerDuels.get().tableRemoved(level, pos);
        super.onRemove(state, level, pos, newState, moved);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (player instanceof ServerPlayer sp) ServerDuels.get().tableClicked(sp, master(pos, state), state.getValue(FACING));
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) { return isMaster(state) ? new DuelTableBlockEntity(pos, state) : null; }
}
