package com.duelhub.client;

import com.duelhub.block.TableLayout;
import com.duelhub.engine.DuelSession;
import com.duelhub.net.DuelNet;
import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Duels being played at tables near you (sent by the server, hands hidden), for drawing them in the world. */
public final class TableClient {
    private TableClient() {}

    /** What to draw on a table: the board, and which side of the table is the snapshot's bottom player. */
    public record View(TableLayout layout, DuelSession.Snapshot snap, int viewSide, boolean seated) {}

    private static final Map<BlockPos, View> views = new ConcurrentHashMap<>();

    static BlockPos pos(JsonObject m) { return new BlockPos(m.get("x").getAsInt(), m.get("y").getAsInt(), m.get("z").getAsInt()); }
    static TableLayout layout(JsonObject m) { return new TableLayout(pos(m), Direction.from2DDataValue(m.get("f").getAsInt())); }

    static void put(JsonObject m) {
        DuelSession.Snapshot s = DuelNet.GSON.fromJson(m.get("snapshot"), DuelSession.Snapshot.class);
        views.put(pos(m), new View(layout(m), s, 0, false));
    }
    static void clear(JsonObject m) { views.remove(pos(m)); }
    static void clearAll() { views.clear(); }
    static int count() { return views.size(); }

    /** The board on this table, or null. You see your own duel from your own snapshot (your face-down cards too). */
    public static View view(BlockPos master) {
        RemoteSession rs = ClientNet.current();
        if (rs != null && !rs.watch && rs.table != null && rs.table.master.equals(master) && rs.snapshot() != null && rs.snapshot().players() != null)
            return new View(rs.table, rs.snapshot(), rs.tableSide, true);
        return views.get(master);
    }
}
