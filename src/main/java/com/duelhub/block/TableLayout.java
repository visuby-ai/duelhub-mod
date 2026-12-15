package com.duelhub.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

/**
 * Where things are on a 3×2 duel table. The table is 3 blocks along "right" and 2 along "forward" (its facing);
 * side 0 sits on the back edge looking forward, side 1 on the front edge looking back.
 * The board uses the duel screen's grid: columns -1..7 (3 is the middle), rows 0..4 (4 is the viewer's
 * Spell/Trap row), seen from the viewer's side.
 */
public final class TableLayout {
    public static final double TOP = 13 / 16.0 + 0.004;
    public static final double CELL_W = 0.30, CELL_H = 0.37, CARD_W = 0.235, CARD_H = CARD_W * 86 / 59;

    public final BlockPos master;
    public final Direction facing;
    public final Vec3 center, right, forward;

    public TableLayout(BlockPos master, Direction facing) {
        this.master = master; this.facing = facing;
        Direction r = facing.getClockWise();
        this.right = new Vec3(r.getStepX(), 0, r.getStepZ());
        this.forward = new Vec3(facing.getStepX(), 0, facing.getStepZ());
        this.center = Vec3.atLowerCornerOf(master).add(0.5, TOP, 0.5).add(right).add(forward.scale(0.5));
    }

    /** The six blocks: part (x 0..2, z 0..1). */
    public BlockPos part(int x, int z) {
        Direction r = facing.getClockWise();
        return master.relative(r, x).relative(facing, z);
    }

    /** Where a player of this side stands (feet). */
    public Vec3 seat(int side) {
        Vec3 c = new Vec3(center.x, master.getY(), center.z);
        return c.add(forward.scale(side == 0 ? -1.55 : 1.55));
    }

    /** The view direction of a seated player (yaw in degrees, Minecraft style). */
    public float seatYaw(int side) {
        Vec3 f = side == 0 ? forward : forward.scale(-1);
        return (float) Math.toDegrees(Math.atan2(-f.x, f.z));
    }
    public static final float SEAT_PITCH = 36;

    /** The world point of a spot on the table (grid units from the middle, seen from a side). */
    public Vec3 at(int viewSide, double u, double v, double up) {
        double s = viewSide == 0 ? 1 : -1;
        return center.add(right.scale(u * s)).add(forward.scale(v * s)).add(0, up, 0);
    }

    /** The middle of a grid cell, as (u, v) from the table's middle, for a viewer on their side. */
    public static double u(double col) { return (col - 3) * CELL_W; }
    public static double v(double row) { return (2 - row) * CELL_H; }

    /** The four corners of a card lying in a cell (viewer's side), for hit-testing on screen. */
    public Vec3[] cellCorners(int viewSide, int col, int row) {
        double cu = u(col), cv = v(row), hw = CARD_W / 2, hh = CARD_H / 2;
        return new Vec3[]{at(viewSide, cu - hw, cv - hh, 0), at(viewSide, cu + hw, cv - hh, 0), at(viewSide, cu + hw, cv + hh, 0), at(viewSide, cu - hw, cv + hh, 0)};
    }
}
