package com.duelhub.server;

import com.duelhub.DuelHub;
import com.duelhub.block.DuelTableBlock;
import com.duelhub.block.TableLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import com.duelhub.data.Banlists;
import com.duelhub.data.CardDb;
import com.duelhub.data.DataManager;
import com.duelhub.data.DeckStore;
import com.duelhub.data.ScriptDir;
import com.duelhub.engine.Duel;
import com.duelhub.engine.DuelSession;
import com.duelhub.engine.Ocg;
import com.duelhub.engine.OcgNative;
import com.duelhub.engine.ReplayData;
import com.duelhub.engine.Resp;
import com.duelhub.net.DuelNet;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.loading.FMLPaths;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Duels between players, run on the server (or the host's game when a single-player world is opened to LAN),
 * so nobody can see the other's hand. Each duel has its own engine thread; players only receive their side.
 * Others on the server can watch (both hands hidden); after a duel both players can ask for a rematch.
 */
public final class ServerDuels {
    private static ServerDuels instance;
    public static synchronized ServerDuels get() { if (instance == null) instance = new ServerDuels(); return instance; }

    private static final int MAX_WATCHERS = 20;

    private record Invite(UUID from, String fromName, int[] main, int[] extra, String banlist, long at) {}
    /** A room waiting for a second player. Private rooms are not listed: they are joined with their 4-digit code. */
    private record Room(String id, UUID host, String hostName, int[] main, int[] extra, String banlist, String code, long at, TableRef table, int hostSide) {}
    /** A duel table in the world (its first block). */
    private record TableRef(ResourceKey<Level> dim, BlockPos master, Direction facing) {
        TableLayout layout() { return new TableLayout(master, facing); }
        boolean same(Level l, BlockPos p) { return l.dimension().equals(dim) && master.equals(p); }
    }
    private static final double TABLE_RANGE = 48;
    private final Map<String, Room> rooms = new LinkedHashMap<>(); // id -> room (one per host)
    private static final long ROOM_LIFETIME = 30 * 60_000;
    private static final class Game {
        final String id;
        final UUID[] players;
        final String[] names;
        final int[][] main, extra;
        final String banlist;
        final Map<UUID, Integer> watchers = new LinkedHashMap<>(); // watcher -> side shown at the bottom
        final ExecutorService thread = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "duelhub-server-duel"); t.setDaemon(true); return t; });
        final boolean[] rematch = new boolean[2];
        Duel duel;
        boolean over;
        int winner = -1, game = 1;
        long overAt;
        Game(String id, UUID[] p, String[] n, int[][] main, int[][] extra, String banlist) { this.id = id; this.players = p; this.names = n; this.main = main; this.extra = extra; this.banlist = banlist; }
        // played at a table: player 0 (the host) sits on hostSide; the board is shown to everyone near it
        TableRef table;
        int hostSide;
        volatile String tableSnapshot;
        final java.util.Set<UUID> tableSeen = new java.util.HashSet<>();
        int side(int seat) { return seat == 0 ? hostSide : 1 - hostSide; }
    }

    private final Map<UUID, Invite> invites = new HashMap<>(); // target -> invite
    private final Map<String, Game> games = new LinkedHashMap<>();
    private final Map<UUID, String> playing = new HashMap<>();
    private final Map<UUID, String> watching = new HashMap<>();
    private MinecraftServer server;
    private DataManager data;

    /** Starts loading the cards, so rooms work at once. A player's own world downloads nothing until somebody asks for a duel there. */
    public void attach(MinecraftServer s) {
        this.server = s;
        if (s.isDedicatedServer() || new DataManager(FMLPaths.GAMEDIR.get()).installed()) data();
    }

    /** The server's card data: downloaded once by itself (a dedicated server has nobody to ask). */
    private DataManager data() {
        if (data == null) {
            data = new DataManager(FMLPaths.GAMEDIR.get());
            if (data.installed()) data.loadAsync(); else { DuelHub.LOG.info("Duel Hub: downloading card data for duels between players"); data.downloadAsync(); }
        }
        return data;
    }

    private void notice(ServerPlayer p, String key, String... args) {
        JsonObject m = new JsonObject(); m.addProperty("t", "notice"); m.addProperty("key", key);
        JsonArray a = new JsonArray(); for (String s : args) a.add(s); m.add("args", a);
        DuelNet.send(p, m);
    }

    private static int[] ints(JsonArray a) { int[] r = new int[a == null ? 0 : Math.min(a.size(), 90)]; for (int i = 0; i < r.length; i++) r[i] = a.get(i).getAsInt(); return r; }
    private ServerPlayer player(UUID u) { return server == null ? null : server.getPlayerList().getPlayer(u); }

    /** Why a deck cannot be used (null = fine): deck rules, then the banlist. */
    private String problem(int[] main, int[] extra, String banlist) {
        CardDb db = data().cards();
        if (db == null) return "duelhub.net.notReady";
        DeckStore.Deck d = new DeckStore.Deck();
        for (int c : main) d.main.add(c);
        for (int c : extra) d.extra.add(c);
        if (!DeckStore.problems(d, db).isEmpty()) return "duelhub.net.badDeck";
        if (banlist != null) {
            List<Integer> all = new ArrayList<>(d.main); all.addAll(d.extra);
            if (!Banlists.over(data().banlists().get(banlist), all, db).isEmpty()) return "duelhub.net.banned";
        }
        return null;
    }

    public void handle(ServerPlayer p, JsonObject m) {
        String t = m.get("t").getAsString();
        UUID me = p.getUUID();
        switch (t) {
            case "challenge" -> {
                freeIfOver(me);
                if (data().state() != DataManager.State.READY) { notice(p, "duelhub.net.notReady"); return; }
                ServerPlayer target = player(UUID.fromString(m.get("target").getAsString()));
                if (target == null || target == p) { notice(p, "duelhub.net.gone"); return; }
                freeIfOver(target.getUUID());
                if (playing.containsKey(target.getUUID())) { notice(p, "duelhub.net.busy", target.getGameProfile().getName()); return; }
                String banlist = m.has("banlist") && !m.get("banlist").getAsString().isEmpty() ? m.get("banlist").getAsString() : null;
                if (banlist != null && data().banlists().get(banlist) == null) banlist = null;
                int[] main = ints(m.getAsJsonArray("main")), extra = ints(m.getAsJsonArray("extra"));
                String why = problem(main, extra, banlist);
                if (why != null) { notice(p, why, banlist == null ? "" : banlist); return; }
                invites.put(target.getUUID(), new Invite(me, p.getGameProfile().getName(), main, extra, banlist, System.currentTimeMillis()));
                JsonObject inv = new JsonObject(); inv.addProperty("t", "invite"); inv.addProperty("from", me.toString()); inv.addProperty("fromName", p.getGameProfile().getName());
                if (banlist != null) inv.addProperty("banlist", banlist);
                DuelNet.send(target, inv);
                notice(p, "duelhub.net.sent", target.getGameProfile().getName());
            }
            case "roomCreate" -> {
                freeIfOver(me);
                if (data().state() != DataManager.State.READY) { notice(p, "duelhub.net.notReady"); return; }
                if (playing.containsKey(me)) { notice(p, "duelhub.net.busy", p.getGameProfile().getName()); return; }
                String banlist = m.has("banlist") && !m.get("banlist").getAsString().isEmpty() ? m.get("banlist").getAsString() : null;
                if (banlist != null && data().banlists().get(banlist) == null) banlist = null;
                int[] main = ints(m.getAsJsonArray("main")), extra = ints(m.getAsJsonArray("extra"));
                String why = problem(main, extra, banlist);
                if (why != null) { notice(p, why, banlist == null ? "" : banlist); return; }
                TableRef table = null; int hostSide = 0;
                if (m.has("table")) { // sit down at a table in the world
                    JsonArray a = m.getAsJsonArray("table");
                    BlockPos pos = new BlockPos(a.get(0).getAsInt(), a.get(1).getAsInt(), a.get(2).getAsInt());
                    table = tableAt(p.serverLevel(), pos);
                    if (table == null || p.position().distanceTo(table.layout().center) > 8) { notice(p, "duelhub.table.gone"); return; }
                    if (tableBusy(table, me)) { notice(p, "duelhub.table.busy"); return; }
                    TableLayout tl = table.layout();
                    hostSide = p.position().distanceToSqr(tl.seat(0)) <= p.position().distanceToSqr(tl.seat(1)) ? 0 : 1;
                }
                closeRoomOf(me);
                if (table != null) sit(p, table, hostSide);
                String code = null;
                if (m.has("private") && m.get("private").getAsBoolean()) {
                    SecureRandom rnd = new SecureRandom();
                    do code = String.format("%04d", rnd.nextInt(10000)); while (roomByCode(code) != null);
                }
                String id = UUID.randomUUID().toString().substring(0, 8);
                rooms.put(id, new Room(id, me, p.getGameProfile().getName(), main, extra, banlist, code, System.currentTimeMillis(), table, hostSide));
                if (code != null) notice(p, "duelhub.room.createdPrivate", code); else notice(p, table != null ? "duelhub.table.created" : "duelhub.room.created");
                sendList(p);
            }
            case "roomClose" -> { closeRoomOf(me); sendList(p); }
            case "roomJoin" -> {
                freeIfOver(me);
                Room r = m.has("code") ? roomByCode(m.get("code").getAsString().trim()) : rooms.get(m.has("id") ? m.get("id").getAsString() : "");
                if (r == null || (r.code() != null && !m.has("code"))) { notice(p, "duelhub.room.notFound"); return; }
                if (r.host().equals(me)) { notice(p, "duelhub.room.own"); return; }
                freeIfOver(r.host());
                ServerPlayer host = player(r.host());
                if (host == null || playing.containsKey(r.host())) { rooms.remove(r.id()); notice(p, "duelhub.room.notFound"); return; }
                if (playing.containsKey(me)) { notice(p, "duelhub.net.busy", p.getGameProfile().getName()); return; }
                int[] main = ints(m.getAsJsonArray("main")), extra = ints(m.getAsJsonArray("extra"));
                String why = problem(main, extra, r.banlist());
                if (why != null) { notice(p, why, r.banlist() == null ? "" : r.banlist()); return; }
                if (r.table() != null && !p.serverLevel().dimension().equals(r.table().dim())) { notice(p, "duelhub.table.elsewhere"); return; }
                rooms.remove(r.id());
                closeRoomOf(me);
                notice(host, "duelhub.room.joined", p.getGameProfile().getName());
                Game g = new Game(r.id(), new UUID[]{r.host(), me}, new String[]{r.hostName(), p.getGameProfile().getName()},
                        new int[][]{r.main(), main}, new int[][]{r.extra(), extra}, r.banlist());
                if (r.table() != null && tableAt(server.getLevel(r.table().dim()), r.table().master()) != null) { g.table = r.table(); g.hostSide = r.hostSide(); }
                start(g, new SecureRandom().nextInt(2)); // coin toss
            }
            case "reply" -> {
                Invite inv = invites.remove(me);
                if (inv == null || System.currentTimeMillis() - inv.at() > 5 * 60_000) { notice(p, "duelhub.net.expired"); return; }
                ServerPlayer from = player(inv.from());
                if (from == null) { notice(p, "duelhub.net.gone"); return; }
                if (!m.get("accept").getAsBoolean()) { notice(from, "duelhub.net.declined", p.getGameProfile().getName()); return; }
                int[] main = ints(m.getAsJsonArray("main")), extra = ints(m.getAsJsonArray("extra"));
                String why = problem(main, extra, inv.banlist());
                if (why != null) { notice(p, why, inv.banlist() == null ? "" : inv.banlist()); invites.put(me, inv); return; } // pick another deck and accept again
                freeIfOver(inv.from()); freeIfOver(me);
                if (playing.containsKey(inv.from()) || playing.containsKey(me)) { notice(p, "duelhub.net.busy", inv.fromName()); return; }
                Game g = new Game(UUID.randomUUID().toString().substring(0, 8), new UUID[]{inv.from(), me},
                        new String[]{inv.fromName(), p.getGameProfile().getName()}, new int[][]{inv.main(), main}, new int[][]{inv.extra(), extra}, inv.banlist());
                start(g, new SecureRandom().nextInt(2)); // coin toss
            }
            case "list" -> sendList(p);
            case "tableNear" -> { // /duelhub table: the nearest table, as if right-clicked
                BlockPos best = null; double bestD = Double.MAX_VALUE;
                for (BlockPos q : BlockPos.betweenClosed(p.blockPosition().offset(-5, -2, -5), p.blockPosition().offset(5, 2, 5))) {
                    var st = p.serverLevel().getBlockState(q);
                    if (st.getBlock() instanceof DuelTableBlock && DuelTableBlock.isMaster(st)) {
                        double d = new TableLayout(q, st.getValue(DuelTableBlock.FACING)).center.distanceToSqr(p.position());
                        if (d < bestD) { bestD = d; best = q.immutable(); }
                    }
                }
                if (best == null) notice(p, "duelhub.table.none");
                else tableClicked(p, best, p.serverLevel().getBlockState(best).getValue(DuelTableBlock.FACING));
            }
            case "watch" -> {
                Game g = games.get(m.get("id").getAsString());
                if (g == null || playing.containsKey(me)) { notice(p, "duelhub.net.gone"); return; }
                if (g.watchers.size() >= MAX_WATCHERS) { notice(p, "duelhub.net.full"); return; }
                unwatch(me);
                g.watchers.put(me, 0);
                watching.put(me, g.id);
                g.thread.execute(() -> publish(g, null));
            }
            case "watchSide" -> { Game g = gameWatched(me); if (g != null) { g.watchers.computeIfPresent(me, (k, v) -> 1 - v); g.thread.execute(() -> publish(g, null)); } }
            case "unwatch" -> unwatch(me);
            default -> {
                String id = playing.get(me);
                Game g = id == null ? null : games.get(id);
                if (g == null) return;
                int seat = g.players[0].equals(me) ? 0 : 1;
                if (t.equals("rematch")) { rematch(g, seat); return; }
                if (g.over) return;
                switch (t) {
                    case "answer" -> step(g, d -> d.respond(seat, Resp.raw(Base64.getDecoder().decode(m.get("bytes").getAsString()))));
                    case "places" -> {
                        int type = m.get("type").getAsInt() == Ocg.R_SELECT_DISFIELD ? Ocg.R_SELECT_DISFIELD : Ocg.R_SELECT_PLACE;
                        JsonArray z = m.getAsJsonArray("zones");
                        int[][] zones = new int[Math.min(z.size(), 7)][];
                        for (int i = 0; i < zones.length; i++) { JsonArray a = z.get(i).getAsJsonArray(); int view = a.get(0).getAsInt(); zones[i] = new int[]{view == 0 ? seat : 1 - seat, a.get(1).getAsInt(), a.get(2).getAsInt()}; }
                        step(g, d -> d.respond(seat, Resp.places(type, d.zonesForCore(zones))));
                    }
                    case "auto" -> step(g, d -> { if (d.prompt != null && d.promptSeat == seat) d.respond(seat, d.helperAnswer()); });
                    case "undo" -> step(g, d -> d.undo(seat));
                    case "concede" -> step(g, d -> d.forfeit(seat));
                    default -> {}
                }
            }
        }
    }

    private Room roomByCode(String code) { for (Room r : rooms.values()) if (code.equals(r.code())) return r; return null; }
    private void closeRoomOf(UUID u) { rooms.values().removeIf(r -> r.host().equals(u)); }

    /** Rooms waiting for a player (and your own), and the duels you can watch. */
    private void sendList(ServerPlayer p) {
        JsonObject out = new JsonObject(); out.addProperty("t", "list");
        JsonArray arr = new JsonArray();
        for (Game g : games.values()) {
            if (g.over && System.currentTimeMillis() - g.overAt > 60_000) continue;
            JsonObject o = new JsonObject();
            o.addProperty("id", g.id); o.addProperty("a", g.names[0]); o.addProperty("b", g.names[1]);
            o.addProperty("turn", g.duel == null ? 0 : g.duel.turn); o.addProperty("game", g.game); o.addProperty("over", g.over);
            o.addProperty("watchers", g.watchers.size());
            if (g.banlist != null) o.addProperty("banlist", g.banlist);
            arr.add(o);
        }
        out.add("duels", arr);
        JsonArray ra = new JsonArray();
        for (Room r : rooms.values()) {
            if (r.host().equals(p.getUUID())) {
                JsonObject mine = new JsonObject(); mine.addProperty("id", r.id());
                if (r.code() != null) mine.addProperty("code", r.code());
                if (r.banlist() != null) mine.addProperty("banlist", r.banlist());
                out.add("myRoom", mine);
                continue;
            }
            if (r.code() != null) continue; // private: joined by code only
            JsonObject o = new JsonObject(); o.addProperty("id", r.id()); o.addProperty("host", r.hostName());
            if (r.table() != null) o.addProperty("table", true);
            if (r.banlist() != null) o.addProperty("banlist", r.banlist());
            ra.add(o);
        }
        out.add("rooms", ra);
        DuelNet.send(p, out);
    }

    /** A finished room (no rematch) does not keep its players from new duels. */
    private void freeIfOver(UUID u) { String id = playing.get(u); Game g = id == null ? null : games.get(id); if (g != null && g.over) close(g); }

    private Game gameWatched(UUID u) { String id = watching.get(u); return id == null ? null : games.get(id); }
    private void unwatch(UUID u) { Game g = gameWatched(u); if (g != null) g.watchers.remove(u); watching.remove(u); }

    private void start(Game g, int firstPlayer) {
        games.put(g.id, g);
        closeRoomOf(g.players[0]); closeRoomOf(g.players[1]);
        playing.put(g.players[0], g.id); playing.put(g.players[1], g.id);
        g.over = false; g.winner = -1; g.rematch[0] = g.rematch[1] = false;
        if (g.table != null) for (int s = 0; s < 2; s++) { ServerPlayer p = player(g.players[s]); if (p != null) sit(p, g.table, g.side(s)); }
        Duel.Config cfg = new Duel.Config();
        cfg.main = g.main; cfg.extra = g.extra; cfg.bot = new boolean[]{false, false};
        cfg.firstPlayer = firstPlayer;
        cfg.names = g.names;
        g.thread.execute(() -> {
            try {
                if (g.duel != null) g.duel.close();
                OcgNative.Lib lib = OcgNative.load(data().dir());
                g.duel = new Duel(lib, data().cards(), new ScriptDir(data().scriptsDir()), cfg);
                g.duel.start();
                publish(g, null);
            } catch (Throwable e) {
                DuelHub.LOG.error("Duel Hub: server duel could not start", e);
                server.execute(() -> { for (UUID u : g.players) { ServerPlayer p = player(u); if (p != null) notice(p, "duelhub.net.failed", String.valueOf(e.getMessage())); } close(g); });
            }
        });
    }

    /** Both players asked: the same decks again, the loser goes first. */
    private void rematch(Game g, int seat) {
        if (!g.over) return;
        ServerPlayer other = player(g.players[1 - seat]);
        if (other == null) { ServerPlayer me = player(g.players[seat]); if (me != null) notice(me, "duelhub.net.gone"); return; }
        g.rematch[seat] = true;
        if (g.rematch[0] && g.rematch[1]) {
            g.game++;
            start(g, g.winner == 0 || g.winner == 1 ? 1 - g.winner : 0);
        } else notice(other, "duelhub.net.rematchAsked", g.names[seat]);
    }

    private interface Step { void run(Duel d); }
    private void step(Game g, Step s) {
        g.thread.execute(() -> {
            String err = null;
            try { if (g.duel != null && !g.over) s.run(g.duel); }
            catch (RuntimeException e) { err = e.getMessage(); }
            if (g.duel != null) publish(g, err);
        });
    }

    /** Sends each player the table from their side, and each watcher theirs (made on the duel's thread, sent on the server thread). */
    private void publish(Game g, String error) {
        Duel d = g.duel;
        String[] json = new String[2], watch = new String[2];
        for (int s = 0; s < 2; s++) {
            json[s] = DuelNet.GSON.toJson(DuelSession.build(d, s, false, false, -1, 0, error));
            watch[s] = DuelNet.GSON.toJson(DuelSession.build(d, s, false, true, -1, 0, null));
        }
        ReplayData replay = d.winner >= 0 ? d.replayData() : null;
        int winner = d.winner;
        TableRef table = g.table;
        if (table != null) g.tableSnapshot = watch[g.hostSide == 0 ? 0 : 1]; // the board as seen from the table's side 0, hands hidden
        server.execute(() -> {
            if (table != null && g.table == table) showTable(g, true);
            boolean ended = replay != null && !g.over;
            if (ended) { g.over = true; g.overAt = System.currentTimeMillis(); g.winner = winner; }
            for (int s = 0; s < 2; s++) {
                ServerPlayer p = player(g.players[s]);
                if (p == null) continue;
                JsonObject m = state(g, s, json[s]);
                m.addProperty("rematch", g.rematch[1 - s]);
                if (ended) { replay.mySeat = s; replay.opponent = g.names[1 - s]; m.add("replay", DuelNet.GSON.toJsonTree(replay)); }
                DuelNet.send(p, m);
            }
            for (var w : g.watchers.entrySet()) {
                ServerPlayer p = player(w.getKey());
                if (p == null) continue;
                JsonObject m = state(g, w.getValue(), watch[w.getValue()]);
                m.addProperty("watch", true);
                DuelNet.send(p, m);
            }
        });
    }

    private JsonObject state(Game g, int seat, String snapshot) {
        JsonObject m = new JsonObject(); m.addProperty("t", "state"); m.addProperty("id", g.id + "#" + g.game); m.addProperty("seat", seat);
        m.addProperty("opponent", g.names[1 - seat]);
        if (g.banlist != null) m.addProperty("banlist", g.banlist);
        if (g.table != null) { JsonObject t = tableJson(g.table); t.addProperty("side", g.side(seat)); m.add("table", t); }
        m.add("snapshot", DuelNet.GSON.fromJson(snapshot, JsonObject.class));
        return m;
    }

    // ---------------------------------------------------------------- tables in the world

    private static JsonObject tableJson(TableRef t) {
        JsonObject o = new JsonObject();
        o.addProperty("x", t.master().getX()); o.addProperty("y", t.master().getY()); o.addProperty("z", t.master().getZ());
        o.addProperty("f", t.facing().get2DDataValue());
        return o;
    }

    /** The table whose first block is here (null: no table). */
    private static TableRef tableAt(Level level, BlockPos master) {
        if (level == null) return null;
        var s = level.getBlockState(master);
        if (!(s.getBlock() instanceof DuelTableBlock) || !DuelTableBlock.isMaster(s)) return null;
        return new TableRef(level.dimension(), master, s.getValue(DuelTableBlock.FACING));
    }

    /** Someone else is playing or waiting at this table. */
    private boolean tableBusy(TableRef t, UUID me) {
        for (Room r : rooms.values()) if (r.table() != null && r.table().equals(t) && !r.host().equals(me)) return true;
        for (Game g : games.values()) if (g.table != null && g.table.equals(t) && !g.over) return true;
        return false;
    }

    /** Puts a player on their side of the table, looking at it. */
    private static void sit(ServerPlayer p, TableRef t, int side) {
        ServerLevel level = p.server.getLevel(t.dim());
        if (level == null) return;
        TableLayout l = t.layout();
        var seat = l.seat(side);
        p.teleportTo(level, seat.x, seat.y, seat.z, l.seatYaw(side), TableLayout.SEAT_PITCH);
    }

    /** Sends the board to everyone near the table (all of them, or only those who don't have it yet). */
    private void showTable(Game g, boolean everyone) {
        TableRef t = g.table;
        String snap = g.tableSnapshot;
        if (t == null || snap == null) return;
        ServerLevel level = server.getLevel(t.dim());
        var center = t.layout().center;
        java.util.Set<UUID> near = new java.util.HashSet<>();
        JsonObject m = null;
        if (level != null) for (ServerPlayer p : level.players()) {
            if (p.position().distanceToSqr(center) > TABLE_RANGE * TABLE_RANGE) continue;
            near.add(p.getUUID());
            if (!everyone && g.tableSeen.contains(p.getUUID())) continue;
            if (m == null) { m = tableJson(t); m.addProperty("t", "table"); m.add("snapshot", DuelNet.GSON.fromJson(snap, JsonObject.class)); }
            DuelNet.send(p, m);
        }
        for (UUID u : g.tableSeen) if (!near.contains(u)) { ServerPlayer p = player(u); if (p != null) clearTable(p, t); }
        g.tableSeen.clear(); g.tableSeen.addAll(near);
    }

    private static void clearTable(ServerPlayer p, TableRef t) { JsonObject m = tableJson(t); m.addProperty("t", "tableClear"); DuelNet.send(p, m); }

    private void hideTable(Game g) {
        if (g.table == null) return;
        for (UUID u : g.tableSeen) { ServerPlayer p = player(u); if (p != null) clearTable(p, g.table); }
        g.tableSeen.clear();
    }

    /** Right-click on a table: what is going on there, for the table screen. */
    public void tableClicked(ServerPlayer p, BlockPos master, Direction facing) {
        TableRef t = tableAt(p.serverLevel(), master);
        if (t == null) { notice(p, "duelhub.table.broken"); return; }
        for (Game g : games.values()) if (t.equals(g.table) && !g.over) {
            int seat = g.players[0].equals(p.getUUID()) ? 0 : g.players[1].equals(p.getUUID()) ? 1 : -1;
            if (seat >= 0) { sit(p, t, g.side(seat)); g.thread.execute(() -> publish(g, null)); } // back to your seat and your screen
            else notice(p, "duelhub.table.busy");
            return;
        }
        JsonObject m = tableJson(t); m.addProperty("t", "tableOpen");
        for (Room r : rooms.values()) if (t.equals(r.table())) {
            JsonObject o = new JsonObject(); o.addProperty("id", r.id()); o.addProperty("host", r.hostName()); o.addProperty("mine", r.host().equals(p.getUUID()));
            if (r.banlist() != null) o.addProperty("banlist", r.banlist());
            if (r.code() != null && r.host().equals(p.getUUID())) o.addProperty("code", r.code());
            o.addProperty("private", r.code() != null);
            m.add("room", o);
        }
        DuelNet.send(p, m);
    }

    /** A table was broken: rooms there close, duels there go on in the flat duel screen. */
    public void tableRemoved(Level level, BlockPos master) {
        if (server == null) return;
        for (Room r : new ArrayList<>(rooms.values())) if (r.table() != null && r.table().same(level, master)) {
            rooms.remove(r.id());
            ServerPlayer h = player(r.host()); if (h != null) notice(h, "duelhub.table.broken");
        }
        for (Game g : games.values()) if (g.table != null && g.table.same(level, master)) {
            hideTable(g);
            g.table = null;
            if (g.duel != null) g.thread.execute(() -> publish(g, null));
        }
    }

    /** Keeps both players in their seats while their duel at a table is being played (they may turn their heads). */
    public void holdSeats() {
        if (server == null) return;
        for (Game g : games.values()) {
            if (g.table == null || g.over) continue;
            for (int s = 0; s < 2; s++) {
                ServerPlayer p = player(g.players[s]);
                ServerLevel level = server.getLevel(g.table.dim());
                if (p == null || level == null || !p.isAlive()) continue;
                var seat = g.table.layout().seat(g.side(s));
                if (p.serverLevel() == level && !p.isPassenger() && p.position().distanceToSqr(seat) < 0.36) continue;
                p.stopRiding();
                p.teleportTo(level, seat.x, seat.y, seat.z, p.getYRot(), p.getXRot());
            }
        }
    }

    /** In a seat with a duel going on: cannot walk away, so must not be hurt by mobs or others meanwhile. */
    public boolean seated(ServerPlayer p) {
        String id = playing.get(p.getUUID());
        Game g = id == null ? null : games.get(id);
        return g != null && g.table != null && !g.over;
    }

    /** Every second: people who walk up to a table see its duel, people who walk away stop receiving it. */
    public void tableTick() {
        if (server == null) return;
        for (Game g : games.values()) if (g.table != null) showTable(g, false);
    }

    private void close(Game g) {
        hideTable(g);
        g.over = true;
        games.remove(g.id);
        for (UUID u : g.players) playing.remove(u, g.id);
        for (UUID u : g.watchers.keySet()) watching.remove(u, g.id);
        g.thread.execute(() -> { if (g.duel != null) g.duel.close(); });
        g.thread.shutdown();
    }

    /** Leaving the server gives up the running duel (and ends the room). */
    public void left(ServerPlayer p) {
        UUID u = p.getUUID();
        invites.remove(u);
        closeRoomOf(u);
        unwatch(u);
        String id = playing.get(u);
        Game g = id == null ? null : games.get(id);
        if (g == null) return;
        int seat = g.players[0].equals(u) ? 0 : 1;
        if (!g.over) step(g, d -> d.forfeit(seat));
        g.thread.execute(() -> server.execute(() -> {
            ServerPlayer other = player(g.players[1 - seat]);
            if (other != null) notice(other, "duelhub.net.left", g.names[seat]);
            close(g);
        }));
    }

    /** Closes rooms whose duel ended long ago (nobody asked for a rematch). */
    public void tick() {
        if (data == null && new DataManager(FMLPaths.GAMEDIR.get()).installed()) data(); // the host just downloaded it from the menu
        long now = System.currentTimeMillis();
        for (Game g : new ArrayList<>(games.values())) if (g.over && now - g.overAt > 10 * 60_000) close(g);
        rooms.values().removeIf(r -> now - r.at() > ROOM_LIFETIME);
    }

    public void stopAll() {
        for (Game g : new ArrayList<>(games.values())) close(g);
        invites.clear(); watching.clear(); rooms.clear();
        server = null;
    }
}
